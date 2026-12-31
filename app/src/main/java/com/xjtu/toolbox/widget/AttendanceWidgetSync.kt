package com.xjtu.toolbox.widget

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.notification.HeadlessSessions
import com.xjtu.toolbox.dev.DemoOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.SlotAttendanceMarks
import com.xjtu.toolbox.schedule.attendanceMarksOf
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus

private const val TAG = "AttendanceSync"

/** 连点两下刷新的防抖：一次查询要几秒，别让它排成队。 */
private const val RAPID_TAP_MS = 8_000L

/**
 * 自动补查的重试间隔：查失败（没网、学校抽风）时别让每次重画都排一个任务。
 *
 * 注意「失败不推进 `last_check_at`」这条不能动 —— `lastCheckAt` 是**成功**问到的时刻，
 * 卡片上那行「08:05 查过」说的是它；失败时若推进它，卡片就会拿一条没查成的时刻冒充事实。
 * 所以自动重试的节流另记一个时间戳（[KEY_LAST_ATTEMPT]）。
 */
private const val AUTO_RETRY_MS = 5 * 60_000L

/** 「正在查询」这个提示最多挂多久：Worker 被系统掐掉时别让卡片永远显示在查。 */
private const val QUERYING_WINDOW_MS = 90_000L

private const val PREFS = "attendance_widget_sync"
private const val KEY_REQUEST_ACCOUNT = "request_account"
private const val KEY_REQUEST_TIME = "request_time"
private const val KEY_REQUEST_MODE = "request_mode"
private const val KEY_REQUEST_MANUAL = "request_manual"
private val attendanceCheckLock = kotlinx.coroutines.sync.Mutex()
private const val KEY_LAST_CHECK = "last_check_at"
private const val KEY_LAST_CHECK_ACCOUNT = "last_check_account"
private const val KEY_QUERY_STARTED_AT = "query_started_at"
private const val KEY_LAST_ATTEMPT = "last_attempt_at"
private const val KEY_LAST_ATTEMPT_MODE = "last_attempt_mode"
private const val KEY_QUERYING_UNTIL = "querying_until"
private const val KEY_QUERYING_OWNER = "querying_owner"
private const val KEY_SWIPE_DAY = "swipe_day"
private const val KEY_SWIPE_MINUTE = "swipe_minute"
private const val KEY_SWIPE_LOCATION = "swipe_location"
private const val KEY_EXEMPT = "exempt_records"
private const val KEY_EXEMPT_OWNER = "exempt_owner"

/** 「不考勤」那份只管这个账号的这一天。 */
private fun exemptOwner(account: String, day: String) = "$account|$day"

/**
 * 这家仓库的小组件缓存都直连 `SharedPreferences`（见 [NoticeWidgetStore]）：
 * 它们只活在 `:app` 里，没必要走 `:shared:model` 那条跨端键值缝，而那个缝也没有 long。
 */
private fun syncPrefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

/**
 * 智能卡片的考勤取数：**一节课只在两个离散时刻去问学校**，其余一概不联网。
 *
 * 2026-11-18 取消的是「每隔几分钟轮询一轮」（`d9110275`），不是「什么都不问」。理由是：
 * 学校没有推送，只能靠问，而问就是一次次登录/请求；而**卡片上说「没刷上」这件事必须新鲜** ——
 * 用户可能早就刷上了、只是学校还没结算，一句过期的断言就没法接受。
 *
 * 于是把「什么时候该问」从「不自动问」细化成两条（§6.3）：
 * - **Q1 上课时刻**：问一次刷卡流水。这是唯一能消除「明明刷了却显示待考勤」的时刻；
 * - **Q2 打卡窗口关**（`XjtuTime` 的 `attendanceEnd`）：再问一次。这时还没有，才说「未查到刷卡」。
 *
 * 外加两条**按需**的补问，都不新增联网点，只是利用「用户此刻在看这张卡片」这个信号：
 * - **欠查兜底**：闹钟会失约（关机、省电推迟），重画时发现 Q1/Q2 到了却没问过，立刻补一次；
 * - **保鲜**：屏幕上写着「未查到刷卡」，而它已经超过 10 分钟，后台补问一次。
 *
 * 判「欠不欠」在 `SmartArbiter.checkNeeded`（纯函数，可单测）；这里只管**怎么问**。
 * 一节课两次、无课日 0 次 —— 一周 20 节课约 40 次，比原来一轮一轮地问省了一个量级。
 *
 * 用户另外打开「下课前没刷上卡提醒」时，每门课下课前再多问一次（已经查到刷上了就不问），
 * 见 `SwipeReminders`；没开的不受影响。
 */
internal object AttendanceWidgetSync {

    /** 最近一次**成功**问过学校的时刻；0 = 从没问过（卡片据此显示「还未查询」）。 */
    fun lastCheckAt(context: Context, account: String? = AccountContext.activeAccountId): Long {
        val p = syncPrefs(context)
        // 这份记录不分账号存，切号后必须认出它是上一个人的
        if (account == null || p.getString(KEY_LAST_CHECK_ACCOUNT, null) != account) return 0L
        return p.getLong(KEY_LAST_CHECK, 0L)
    }

    /** 本机记下的今天那条刷卡；没有（或不是今天的、不是 [account] 的）返回 null。 */
    fun todaySwipe(context: Context, day: String, account: String? = AccountContext.activeAccountId): LocalSwipe? {
        val p = syncPrefs(context)
        // 刷卡与 KEY_LAST_CHECK_ACCOUNT 在 saveStreams 里同一次 apply 落盘，归属看它即可
        if (account == null || p.getString(KEY_LAST_CHECK_ACCOUNT, null) != account) return null
        if (p.getString(KEY_SWIPE_DAY, null) != day) return null
        val minute = p.getInt(KEY_SWIPE_MINUTE, -1)
        if (minute < 0) return null
        return LocalSwipe(minute, p.getString(KEY_SWIPE_LOCATION, null).orEmpty())
    }

    /** 今天学校标了「不考勤」的那几节；没问到过（或不是今天的、不是 [account] 的）返回 null。 */
    fun todayExempt(context: Context, day: String, account: String? = AccountContext.activeAccountId): SlotAttendanceMarks? {
        val p = syncPrefs(context)
        if (account == null || p.getString(KEY_EXEMPT_OWNER, null) != exemptOwner(account, day)) return null
        return p.getString(KEY_EXEMPT, null)?.let { attendanceMarksOf(AppJson.decodeFromString<List<AttendanceWaterRecord>>(it)) }
    }

    /** 正在后台查（点了刷新之后那一小会儿）。 */
    fun isQuerying(context: Context): Boolean =
        System.currentTimeMillis() < syncPrefs(context).getLong(KEY_QUERYING_UNTIL, 0L)

    /**
     * 去问一次学校（用户点了「刷新」）。
     *
     * 用 KEEP 而不是 REPLACE：连点两下也只排一个任务；[RAPID_TAP_MS] 内重复点直接忽略。
     */
    fun requestSync(context: Context) {
        if (DemoOptions.isActive()) return
        val now = System.currentTimeMillis()
        if (now - lastCheckAt(context) < RAPID_TAP_MS && isQuerying(context)) return
        recordAttempt(context, now)
        enqueue(context, manual = true)
    }

    /**
     * 卡片自己判出「这一屏还欠一次查询」时排的那一枪（欠查兜底 / 保鲜补查）。
     *
     * 和 [requestSync] 分开，只多一条节流：查失败时每 5 分钟最多重试一次，
     * 否则每次重画（闹钟、划屏、换包）都会排一个注定失败的任务。
     */
    fun requestAutoSync(context: Context) {
        if (DemoOptions.isActive()) return
        val now = System.currentTimeMillis()
        if (autoBlocked(context, now)) return
        recordAttempt(context, now)
        enqueue(context)
    }

    /** 手动、自动两个入口共用：尝试时刻连同模式一起记，手动查失败后紧跟的自动补查同样受节流。 */
    internal fun recordAttempt(context: Context, now: Long) {
        syncPrefs(context).edit().putLong(KEY_LAST_ATTEMPT, now).putString(KEY_LAST_ATTEMPT_MODE, DemoOptions.modeToken).apply()
    }

    internal fun autoBlocked(context: Context, now: Long): Boolean {
        val prefs = syncPrefs(context)
        return autoThrottled(now, prefs.getLong(KEY_LAST_ATTEMPT, 0L), prefs.getString(KEY_LAST_ATTEMPT_MODE, null), DemoOptions.modeToken)
    }

    /** 节流只认同一模式下的尝试：演示模式进出会换 modeToken，演示期间提前收工的任务不拖住退出后的补查。 */
    internal fun autoThrottled(now: Long, lastAttempt: Long, attemptMode: String?, mode: String): Boolean =
        attemptMode == mode && now - lastAttempt < AUTO_RETRY_MS

    /** 「正在查询」提示的归属：同一账号、同一模式下的手动任务才能清掉它。 */
    internal fun queryingOwner(account: String?, mode: String): String = "$account|$mode"

    private fun enqueue(context: Context, manual: Boolean = false) {
        val generation = DemoOptions.generation
        DemoOptions.publishIfCurrent(generation) {
            if (DemoOptions.isActive()) return@publishIfCurrent
            val owner = com.xjtu.toolbox.account.AccountStore().activeAccount() ?: return@publishIfCurrent
            if (owner.password.isBlank()) return@publishIfCurrent
            // 旧账号和演示前处于退避期的任务都不会占用当前模式的位置。
            val mode = DemoOptions.modeToken
            val name = "attendance_widget_sync:${owner.accountId}:" + (if (manual) "manual" else "auto") + ":$mode"
            runCatching {
                WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                    name,
                    ExistingWorkPolicy.KEEP,
                    OneTimeWorkRequestBuilder<AttendanceSyncWorker>()
                        .setInputData(androidx.work.workDataOf(
                            KEY_REQUEST_ACCOUNT to owner.accountId,
                            KEY_REQUEST_TIME to System.currentTimeMillis(),
                            KEY_REQUEST_MODE to mode,
                            KEY_REQUEST_MANUAL to manual,
                        ))
                        .setBackoffCriteria(androidx.work.BackoffPolicy.LINEAR, 5, java.util.concurrent.TimeUnit.MINUTES)
                        .build(),
                )
            }.onFailure { Log.w(TAG, "排不上自查任务", it) } // l10n-ignore
        }
    }

    /** 点了刷新按钮：先把「正在查询」挂上，卡片立刻能看到反馈。 */
    internal fun markQuerying(context: Context) {
        if (DemoOptions.isActive()) return
        syncPrefs(context).edit()
            .putLong(KEY_QUERYING_UNTIL, System.currentTimeMillis() + QUERYING_WINDOW_MS)
            .putString(KEY_QUERYING_OWNER, queryingOwner(com.xjtu.toolbox.account.AccountStore().activeAccountId(), DemoOptions.modeToken))
            .apply()
    }

    /** [owner] 为 null 时无条件清（进演示）；否则只清自己挂的提示，别的任务较新的提示留着。 */
    internal fun clearQuerying(context: Context, owner: String? = null) {
        val prefs = syncPrefs(context)
        val stored = prefs.getString(KEY_QUERYING_OWNER, null)
        if (owner != null && stored != null && stored != owner) return
        prefs.edit().remove(KEY_QUERYING_UNTIL).remove(KEY_QUERYING_OWNER).apply()
    }
}

/**
 * 真正去问学校的那一次。独立成顶层类而不是嵌在 object 里：WorkManager 是**反射按类名**
 * 实例化 Worker 的，顶层公开类最不容易在这种地方被 R8 或嵌套规则坑掉。
 */
class AttendanceSyncWorker(context: Context, params: WorkerParameters) :
    CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val generation = DemoOptions.generation
        if (DemoOptions.isActive()) return Result.retry()
        try {
            // Old queued work has no account input and follows the original active-account behavior.
            return AttendanceCheck(applicationContext, inputData.getLong(KEY_REQUEST_TIME, Long.MAX_VALUE))
                .run(generation, inputData.getString(KEY_REQUEST_ACCOUNT)).result
        } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
            return if (generation != DemoOptions.generation) Result.retry() else Result.success()
        } finally {
            // 手动任务收尾时撤掉自己挂的「正在查询…」；自动任务不挂提示，也不碰别人的。
            if (inputData.getBoolean(KEY_REQUEST_MANUAL, false)) DemoOptions.publishIfCurrent(generation) {
                AttendanceWidgetSync.clearQuerying(
                    applicationContext,
                    AttendanceWidgetSync.queryingOwner(inputData.getString(KEY_REQUEST_ACCOUNT), inputData.getString(KEY_REQUEST_MODE).orEmpty()),
                )
            }
        }
    }
}

/**
 * 问一次学校「今天刷上了没有」，结果落盘、重画卡片。智能卡片和下课前提醒共用：同一把锁，一次只有一个在问。
 *
 * [requestTime] 之后已经有人问成过就不再问；要求这次一定重新问的传 `Long.MAX_VALUE`。
 */
internal class AttendanceCheck(private val context: Context, private val requestTime: Long) {

    /** [streams] 是这次问到的今天的刷卡流水，没问到为 null；[site] 是当时的会话，接着问别的用。 */
    class Outcome(
        val result: androidx.work.ListenableWorker.Result,
        val streams: List<com.xjtu.toolbox.attendance.AttendanceStream>? = null,
        val site: SiteSession? = null,
    )

    private val done = Outcome(androidx.work.ListenableWorker.Result.success())
    private val retry = Outcome(androidx.work.ListenableWorker.Result.retry())

    suspend fun run(generation: Long, requestedAccount: String?): Outcome =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO + com.xjtu.toolbox.auth.SilentReAuth()) {
            val owner = com.xjtu.toolbox.account.AccountStore().activeAccount() ?: return@withContext done
            if (requestedAccount != null && requestedAccount != owner.accountId) return@withContext done
            HeadlessSessions.manager() ?: return@withContext if (generation != DemoOptions.generation) retry else done
            DemoOptions.normalOperation {
                if (owner.accountId != AccountContext.activeAccountId) done
                else if (generation != DemoOptions.generation) retry
                else attendanceCheckLock.withLock {
                    com.xjtu.toolbox.auth.checkSessionGuard()
                    sync(generation, owner.accountId, owner.accountType == AccountType.POSTGRADUATE)
                }
            }
        }

    private suspend fun sync(generation: Long, account: String, postgraduate: Boolean): Outcome {
        AccountContext.restoreIfNeeded()
        // 没配账号 / 没密码就别折腾：后台没法弹登录
        if (!HeadlessSessions.hasAccount()) return done

        if (alreadyChecked(account)) {
            // 上次落盘后进程可能在重画前被杀，WorkManager 会把这个任务重跑到这里：补一次重画。
            SmartWidgetUpdater.requestUpdate(context)
            return done
        }
        val epoch = AccountContext.switchEpoch
        fun current() = !DemoOptions.isActive() && DemoOptions.generation == generation &&
            AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == account
        fun obsoleteResult() = if (generation != DemoOptions.generation) retry else done
        val day = todayOnCampus().toString()
        if (!current()) return obsoleteResult()
        val site = runCatching { HeadlessSessions.site(LoginType.ATTENDANCE) }.getOrElse {
            if (it is CancellationException) throw it
            return obsoleteResult()
        } ?: return obsoleteResult()

        if (!current()) return obsoleteResult()
        // 刷卡流水：实时，这就是「刷上了没有」的第一手信号
        val queryStartedAt = System.currentTimeMillis()
        val streams = runCatching { AttendanceApi(site).getStreams(day, day) }
            .onFailure {
                if (it is CancellationException) throw it
                Log.d(TAG, "刷卡流水拉取失败：${it.message}") // l10n-ignore
            }
            .getOrNull() ?: return obsoleteResult()

        if (!saveStreams(generation, account, day, queryStartedAt, streams, ::current)) return obsoleteResult()

        // 顺手把今天的考勤结果补一次：结算出来了就让卡片换成「已打卡 · 正常/迟到」
        if (current()) {
            try {
                refreshTodayResult(site, day, account, postgraduate, generation, ::current)
            } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
                // The stream check was already committed. Do not replay it for optional details.
            }
        }
        // 查完立刻重画，用户下一刻看桌面就是新的
        SmartWidgetUpdater.requestUpdate(context)
        return Outcome(androidx.work.ListenableWorker.Result.success(), streams, site)
    }

    private fun alreadyChecked(account: String): Boolean {
        val prefs = syncPrefs(context)
        return checkSatisfied(
            prefs.getString(KEY_LAST_CHECK_ACCOUNT, null), prefs.getLong(KEY_QUERY_STARTED_AT, 0L),
            account, requestTime,
        )
    }

    private fun saveStreams(
        generation: Long,
        account: String,
        day: String,
        queryStartedAt: Long,
        streams: List<com.xjtu.toolbox.attendance.AttendanceStream>,
        current: () -> Boolean,
    ): Boolean {
        val latest = LocalSwipe.latest(streams, day, singleDay = true)
        if (latest == null && streams.any { it.effective }) return false

        val editor = syncPrefs(context).edit()
        if (latest != null) {
            editor.putString(KEY_SWIPE_DAY, day)
            editor.putInt(KEY_SWIPE_MINUTE, latest.minuteOfDay)
            editor.putString(KEY_SWIPE_LOCATION, latest.location)
        } else {
            // 今天还没刷上：清掉上一次的（跨天 / 补刷失败留下的旧结论不能拿来显示）
            editor.remove(KEY_SWIPE_DAY).remove(KEY_SWIPE_MINUTE).remove(KEY_SWIPE_LOCATION)
        }
        // 只有真的问到了才推进这个时刻：拉取失败时卡片不该显示「刚刚查过」
        var committed = false
        DemoOptions.publishIfCurrent(generation) {
            if (current()) {
                editor.putLong(KEY_LAST_CHECK, queryStartedAt)
                    .putLong(KEY_QUERY_STARTED_AT, queryStartedAt)
                    .putString(KEY_LAST_CHECK_ACCOUNT, account)
                    .apply()
                committed = true
            }
        }
        return committed
    }

    /**
     * 把今天这一天的考勤结果并进落盘分片。
     *
     * 只拉今天（不是整学期）：卡片要的就是这一格，`merge` 会按 `sbh` 新盖旧，
     * 不动整学期那份的其余记录。
     */
    private suspend fun refreshTodayResult(
        site: SiteSession, day: String, account: String?, postgraduate: Boolean, generation: Long, current: () -> Boolean,
    ) {
        runCatching {
            val api = AttendanceApi(site)
            val bh = api.getTermBh()
            if (!current()) return
            val terms = runCatching { api.getTermList() }.getOrDefault(emptyList())
            val termCode = AttendanceRecordStore.termCodeOf(terms, bh) ?: return
            if (!current()) return
            val today = api.fetchWaterRecords(bh, day, day)
            DemoOptions.publishIfCurrent(generation) {
                if (account != null && current()) syncPrefs(context).edit()
                    .putString(KEY_EXEMPT, AppJson.encodeToString(today.exempt))
                    .putString(KEY_EXEMPT_OWNER, exemptOwner(account, day))
                    .apply()
            }
            val fresh = today.records
            if (fresh.isEmpty()) return

            val cached = AttendanceRecordStore.load(postgraduate, termCode, account)
            DemoOptions.publishIfCurrent(generation) {
                if (current()) AttendanceRecordStore.save(
                    postgraduate,
                    AttendanceRecordStore.mergedShard(
                        termCode = termCode,
                        fresh = fresh,
                        cached = cached,
                        // 只拉了今天，**不是**整学期：绝不能让 fullScanAt 前进，
                        // 否则老师期末补的早期考勤永远等不到那次全量重扫。
                        fullScan = false,
                        now = System.currentTimeMillis(),
                    ),
                    account,
                )
            }
        }.onFailure {
            if (it is CancellationException) throw it
            Log.d(TAG, "补今天考勤结果失败：${it.message}") // l10n-ignore
        }
    }
}

/** 本账号有一次在请求之后开始的成功查询，就算已满足；旧缓存没有请求时间（MAX_VALUE），不算。 */
internal fun checkSatisfied(lastAccount: String?, lastStartedAt: Long, account: String, requestTime: Long): Boolean =
    lastAccount == account && lastStartedAt >= requestTime

/** `2026-11-18 14:14:37` → 距 00:00 的分钟；解析不出返回 null。 */
internal fun minuteOfDay(collectTime: String): Int? = LocalSwipe.minuteOfDay(collectTime)
