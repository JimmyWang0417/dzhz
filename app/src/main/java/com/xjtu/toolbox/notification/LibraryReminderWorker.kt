package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.library.AppLibrarySession
import com.xjtu.toolbox.library.LibraryApi
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

private const val TAG = "LibraryReminder"

/**
 * 到点了去问一次图书馆：那件必须做的事做了没有。
 *
 * **必须现查，不能凭 App 自己记的状态判断**：学生完全可能走到闸机前刷卡签到，
 * 这件事 App 一无所知。只有 `getMyBooking` 现在还把「入馆签到」列为可做操作，
 * 才说明真的还没签。做过了就悄悄退出，一条通知也不发。
 */
class LibraryReminderWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (!ReminderStore.isEnabled(ReminderKind.LIBRARY)) return Result.success()

        val action = inputData.getString(KEY_ACTION) ?: return Result.success()
        val attempt = inputData.getInt(KEY_ATTEMPT, 1)

        val owner = AccountStore().activeAccountId() ?: return Result.success()
        if (inputData.getString(KEY_ACCOUNT)?.let { it != owner } == true) return Result.success()
        val generation = DemoOptions.generation
        if (DemoOptions.isActive()) return Result.retry()

        try {
            withContext(Dispatchers.IO) { checkBooking(owner, generation, action, attempt) }
        } catch (_: StaleSessionOperation) {
            return if (generation != DemoOptions.generation) Result.retry() else Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 座位有硬截止时间，过了就没意义：重试几次还不行就放弃，不无限重试
            if (runAttemptCount >= MAX_ERROR_RETRIES) {
                Log.w(TAG, "查预约连续失败，放弃这一次提醒：${e.message}") // l10n-ignore
                return Result.success()
            }
            Log.w(TAG, "查预约失败，稍后重试：${e.message}") // l10n-ignore
            return Result.retry()
        }
        return if (generation != DemoOptions.generation) Result.retry() else Result.success()
    }

    private suspend fun checkBooking(owner: String, generation: Long, action: String, attempt: Int) {
        HeadlessSessions.manager() ?: return
        val current = DemoOptions.captureNormalSession()
        fun ownsCheck() = current() && generation == DemoOptions.generation && AccountContext.activeAccountId == owner
        withSessionGuard(::ownsCheck) {
            val site = HeadlessSessions.site(LoginType.LIBRARY) ?: return@withSessionGuard
            val fetchedAtMs = System.currentTimeMillis()
            val booking = LibraryApi(AppLibrarySession(site)).fetchMyBooking().getOrThrow()
            DemoOptions.publishIfCurrent(generation) {
                if (ownsCheck()) publishBooking(booking, action, attempt, owner, fetchedAtMs)
            }
        }
    }

    private fun publishBooking(booking: MyBookingInfo?, action: String, attempt: Int, owner: String, fetchedAtMs: Long) {
        val app = applicationContext
        // 顺带告诉自动勿扰：到点一查发现已经在闸机签过到（「使用中」）就该开了，离馆了就该关
        com.xjtu.toolbox.library.LibraryStatus.publishPresence(app, booking, owner)
        val pending = pendingAction(action, booking?.actionUrls?.keys.orEmpty())
        if (pending == null) {
            ReminderNotifier.cancelLibrary(app)
            if (com.xjtu.toolbox.library.LibraryCountdownRules.kindOf(booking) == null) {
                val cleared = com.xjtu.toolbox.library.LibrarySeatStore.clearTimerIfNotSuperseded(
                    app, AccountContext.suffixFor(owner), fetchedAtMs,
                )
                if (cleared && owner == AccountContext.activeAccountId) {
                    LibraryCountdownNotifier.cancel(app)
                    com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                }
            }
            return
        }
        ReminderNotifier.notifyLibrary(app, owner, pending, booking?.seatId)
        // 恢复只补发通知，不动既有的复查排程和倒计时
        if (action == ACTION_RETURN && attempt < MAX_RETURN_CHECKS) {
            LibraryReminderScheduler.scheduleReturnCheck(app, attempt + 1, owner)
        }
        // 签到第一次提醒之后还没签：快到 30 分钟时再叫一次（同一条通知原地更新）
        if (action == ACTION_CHECK_IN && attempt == 1) {
            LibraryReminderScheduler.scheduleLastCheckIn(app, owner)
        }
    }

    companion object {
        const val KEY_ACTION = "action"
        const val KEY_ACCOUNT = "library_reminder_account"
        const val KEY_ATTEMPT = "attempt"
        const val ACTION_CHECK_IN = "入馆签到" // l10n-ignore
        const val ACTION_RETURN = "中途返回" // l10n-ignore

        /** 退出演示后补发被撤下的通知：现查预约，还有哪项待签就发哪项。 */
        const val ACTION_RESTORE = "restore"

        internal fun pendingAction(action: String, pending: Set<String>): String? =
            if (action == ACTION_RESTORE) listOf(ACTION_CHECK_IN, ACTION_RETURN).firstOrNull { it in pending }
            else action.takeIf { it in pending }

        /** 中途返回最多复查这么多轮；配合 [LibraryReminderScheduler.RETURN_INTERVAL_MINUTES] 约 4 小时封顶。 */
        const val MAX_RETURN_CHECKS = 12

        /** 查预约出错时最多重试几次（退避 10 秒起线性增长，几分钟内放弃）。 */
        const val MAX_ERROR_RETRIES = 5
    }
}

/**
 * 「人还在不在馆」的后台确认：自动勿扰记着在馆时，30 分钟一轮的兜底任务（[DynamicScheduleWatchdogWorker]）
 * 顺带现查一次预约。离馆了就把勿扰还原；查到还是「使用中」就给在馆状态续期。
 * 查不到（断网、掉登录）什么也不做，等在馆状态过期自己还原（见 [AutoDndScheduler.LIBRARY_STALE_MS]）。
 */
internal object LibraryPresenceCheck {
    suspend fun run(context: Context): Job? {
        if (DemoOptions.isActive() || !LibraryArrivalWatch.wanted(context)) return null
        val owner = AccountStore().activeAccountId() ?: return null
        if (AutoDndScheduler.libraryInsideUntil(context, System.currentTimeMillis(), owner) == null) return null
        return try {
            (LibraryBookingProbe.fetch(context, owner) as? LibraryProbeResult.Got)?.dndRefresh
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "在馆确认没查到预约，等它自己过期：${e.message}") // l10n-ignore
            null
        }
    }
}

/**
 * 按当前预约状态排 / 撤图书馆提醒。
 *
 * 入口只有一个：页面每次拿到新的「我的预约」就调一次 [sync]。预约、换座、
 * 中途离开、签到完成全都会经过那里，不必在每个动作后各挂一段排程逻辑。
 */
object LibraryReminderScheduler {

    private const val UNIQUE_CHECK_IN = "library_check_in"
    private const val UNIQUE_RETURN = "library_return"
    private const val WORK_TAG = "library_reminders"

    /**
     * 学校给 30 分钟签到。可 App 不知道预约是几点约的（页面上不给时间），只知道自己第一次看到它的时刻——
     * 在自助机或别的设备上约的座，App 看到时可能已经过去一阵了。所以叫两次：
     * 看到后 [CHECK_IN_FIRST_MINUTES] 分钟先叫一次，[CHECK_IN_LAST_MINUTES] 分钟还没签再叫一次。
     */
    private const val CHECK_IN_FIRST_MINUTES = 15L
    private const val CHECK_IN_LAST_MINUTES = 25L

    internal const val RETURN_INTERVAL_MINUTES = 20L

    /** 饭点的回馆提示推迟这么久。 */
    private const val MEAL_RETURN_EXTRA_MINUTES = 30L

    internal fun isMealTime(minuteOfDay: Int): Boolean =
        com.xjtu.toolbox.library.LibraryCountdownRules.isMealTime(minuteOfDay)

    internal fun returnDelayMinutes(minuteOfDay: Int): Long =
        if (isMealTime(minuteOfDay)) RETURN_INTERVAL_MINUTES + MEAL_RETURN_EXTRA_MINUTES else RETURN_INTERVAL_MINUTES

    private fun campusMinuteOfDay(): Int = nowOnCampus().let { it.hour * 60 + it.minute }

    fun sync(context: Context, booking: MyBookingInfo?, owner: String? = AccountStore().activeAccountId()) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!ReminderStore.isEnabled(ReminderKind.LIBRARY)) {
            wm.cancelAllWorkByTag(WORK_TAG)
            wm.cancelUniqueWork(UNIQUE_CHECK_IN)
            wm.cancelUniqueWork(UNIQUE_RETURN)
            ReminderNotifier.cancelLibrary(app)
            return
        }

        if (owner == null || owner != AccountStore().activeAccountId()) return
        val checkInWork = "$UNIQUE_CHECK_IN:$owner"
        val returnWork = "$UNIQUE_RETURN:$owner"
        val pending = booking?.actionUrls?.keys.orEmpty()
        // #203：已无待签项，撤掉提醒
        if (LibraryReminderWorker.ACTION_CHECK_IN !in pending && LibraryReminderWorker.ACTION_RETURN !in pending) {
            ReminderNotifier.cancelLibrary(app)
        }
        if (LibraryReminderWorker.ACTION_CHECK_IN in pending) {
            // KEEP 而不是 REPLACE：30 分钟是从预约那一刻起算的，页面每刷新一次就把
            // 倒计时重置一次，等于永远叫不响。
            wm.enqueueUniqueWork(
                checkInWork,
                ExistingWorkPolicy.KEEP,
                request(LibraryReminderWorker.ACTION_CHECK_IN, 1, CHECK_IN_FIRST_MINUTES, owner),
            )
        } else {
            wm.cancelUniqueWork(checkInWork)
            wm.cancelUniqueWork("$checkInWork:last")
        }

        if (LibraryReminderWorker.ACTION_RETURN in pending) {
            // #730：饭点暂离多半是去吃饭，第一次回馆提示推迟半小时再叫；
            // 暂离窗口有 60 分钟，50 分钟叫人仍赶得上回去
            wm.enqueueUniqueWork(
                returnWork,
                ExistingWorkPolicy.KEEP,
                request(LibraryReminderWorker.ACTION_RETURN, 1, returnDelayMinutes(campusMinuteOfDay()), owner),
            )
        } else {
            wm.cancelUniqueWork(returnWork)
        }
    }

    /** 单独的唯一任务，不碰签到 / 返座那两条的 KEEP 倒计时。 */
    internal fun scheduleRestore(context: Context, owner: String) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "library_restore:$owner",
            ExistingWorkPolicy.REPLACE,
            request(LibraryReminderWorker.ACTION_RESTORE, 1, 0, owner),
        )
    }

    /** 签到的第二次提醒：第一次提醒之后接着排，到点仍没签才发。 */
    internal fun scheduleLastCheckIn(context: Context, owner: String) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "$UNIQUE_CHECK_IN:$owner:last",
            ExistingWorkPolicy.KEEP,
            request(LibraryReminderWorker.ACTION_CHECK_IN, 2, CHECK_IN_LAST_MINUTES - CHECK_IN_FIRST_MINUTES, owner),
        )
    }

    internal fun scheduleReturnCheck(context: Context, attempt: Int, owner: String) {
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            "$UNIQUE_RETURN:$owner",
            ExistingWorkPolicy.REPLACE,
            request(LibraryReminderWorker.ACTION_RETURN, attempt, RETURN_INTERVAL_MINUTES, owner),
        )
    }

    private fun request(action: String, attempt: Int, delayMinutes: Long, owner: String) =
        OneTimeWorkRequestBuilder<LibraryReminderWorker>()
            .addTag(WORK_TAG)
            .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 10, TimeUnit.SECONDS)
            .setInputData(
                Data.Builder()
                    .putString(LibraryReminderWorker.KEY_ACTION, action)
                    .putInt(LibraryReminderWorker.KEY_ATTEMPT, attempt)
                    .putString(LibraryReminderWorker.KEY_ACCOUNT, owner)
                    .build()
            )
            // 只要网络，不要 batteryNotLow：座位是有硬截止时间的，
            // 低电量时推迟半小时等于这条提醒作废。
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
}
