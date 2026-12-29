package com.xjtu.toolbox.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.XjtuApp
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.LocalAgenda
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.widget.AttendanceCheck
import com.xjtu.toolbox.widget.AttendanceWidgetSync
import com.xjtu.toolbox.widget.ScheduleCards
import com.xjtu.toolbox.widget.smart.SwipeReminderRules
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Block
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import java.util.concurrent.TimeUnit

private const val TAG = "SwipeReminder"

/**
 * 下课前还没查到刷卡记录就提醒一声（#1227）。哪些课要看、答了之后怎么判在 [SwipeReminderRules]；
 * 这里排唤醒、问学校、发通知。
 *
 * 平时只读本机课表，把唤醒排到今天下一门课的下课前 10 分钟；今天没有了就排到明天零点过后重算。
 * 和上课提醒一样用精确闹钟，另有一个 WorkManager 任务兜底（部分国产系统清后台会连带清闹钟）。
 * 没放智能小组件也能用，查询和小组件走同一个 [AttendanceCheck]。
 */
internal object SwipeReminders {
    private const val UNIQUE = "swipe_reminder"
    private val lock = Mutex()

    private class Plan(val account: String, val blocks: List<Block>)

    fun requestSync(context: Context): Job {
        val app = context.applicationContext as XjtuApp
        return app.applicationScope.launch(Dispatchers.IO) { sync(app) }
    }

    /** 重排唤醒，不联网。[fromWorker]：在自己的任务里排下一个，不能顶掉（取消）正在跑的自己。 */
    fun sync(context: Context, fromWorker: Boolean = false) {
        runCatching {
            // 没有通知权限也不排：问了学校也发不出去，还会把这节课记成提醒过。给了权限后下次重排再接上
            if (!ReminderStore.isEnabled(ReminderKind.SWIPE) || DemoOptions.isActive() || !HeadlessSessions.hasAccount() ||
                !ReminderNotifier.canPost(context)
            ) {
                context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
                WorkManager.getInstance(context).cancelUniqueWork(UNIQUE)
                return
            }
            val now = nowOnCampus()
            val plan = plan(context, now.date)
            val minute = plan?.blocks.orEmpty()
                .filter { it.endMinute > now.minuteOfDay && !isDone(plan!!.account, it) }
                .minOfOrNull { it.askMinute(isTried(plan!!.account, it)) }
            val at = if (minute != null) campusEpochMsOf(LocalDateTime(now.date, LocalTime(minute / 60, minute % 60)))
            else campusEpochMsOf(LocalDateTime(now.date.plus(1, DateTimeUnit.DAY), LocalTime(0, 5)))
            schedule(context, at, fromWorker)
        }.onFailure { Log.w(TAG, "排期失败", it) } // l10n-ignore
    }

    private fun schedule(context: Context, at: Long, fromWorker: Boolean) {
        val delay = at - System.currentTimeMillis()
        val request = OneTimeWorkRequestBuilder<SwipeReminderWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .apply {
                // 到点了的加急跑：下课前只有十分钟，按普通任务排可能被省电推过去。加急的不能带延迟
                if (delay > 0) setInitialDelay(delay, TimeUnit.MILLISECONDS)
                else setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            }
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            UNIQUE, if (fromWorker) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request,
        )
        val alarm = alarmIntent(context)
        if (delay > 0) scheduleIdleWakeup(context, at, alarm)
        else context.getSystemService(AlarmManager::class.java)?.cancel(alarm)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, RequestCodes.SWIPE_REMINDER_ALARM, Intent(context, SwipeReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** 当前账号今天要看的课；没有账号或没同步过课表为 null。 */
    private fun plan(context: Context, today: LocalDate): Plan? {
        val account = AccountStore().activeAccountId() ?: return null
        val agenda = LocalAgenda.load(context) ?: return null
        val exams = ScheduleCache.readExams(DataCache(context, account), agenda.termCode).orEmpty()
        return Plan(account, SwipeReminderRules.blocksOn(agenda, today, ScheduleCards.examsToWidgetCourses(exams, today, nowOnCampus())))
    }

    private fun isDone(account: String, block: Block) = ReminderStore.hasSeen(ReminderKind.SWIPE, "$account|${block.id}")
    private fun isTried(account: String, block: Block) = ReminderStore.hasSeen(ReminderKind.SWIPE, "try|$account|${block.id}")
    private fun markDone(account: String, block: Block) = ReminderStore.markSeen(ReminderKind.SWIPE, listOf("$account|${block.id}"))

    /** 到点的课逐门去问。没问到的记一次，下课前 5 分钟再试最后一次，还是没有就算了。 */
    suspend fun check(context: Context) = lock.withLock {
        if (!ReminderStore.isEnabled(ReminderKind.SWIPE) || DemoOptions.isActive() || !ReminderNotifier.canPost(context)) return@withLock
        val now = nowOnCampus()
        val plan = withContext(Dispatchers.IO) { plan(context, now.date) } ?: return@withLock
        plan.blocks.filter {
            now.minuteOfDay in it.askMinute(isTried(plan.account, it)) until it.endMinute && !isDone(plan.account, it)
        }.forEach { block ->
            val verdict = try {
                ask(context, plan.account, block)
            } catch (e: StaleSessionOperation) {
                return@withLock // 中途切了账号：这一轮作废
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "没问到：${e.message}") // l10n-ignore
                Verdict.UNKNOWN
            }
            if (verdict == Verdict.UNKNOWN && !isTried(plan.account, block)) {
                ReminderStore.markSeen(ReminderKind.SWIPE, listOf("try|${plan.account}|${block.id}"))
                return@forEach
            }
            if (verdict == Verdict.REMIND && stillWanted(plan.account, block)) {
                val (title, text) = SwipeReminderRules.text(block)
                ReminderNotifier.notifySwipe(context, title, text)
            }
            markDone(plan.account, block)
        }
    }

    /** 问学校要几秒到几十秒，发之前再看一眼：没下课、没切账号、开关还开着。 */
    private fun stillWanted(account: String, block: Block): Boolean {
        val now = nowOnCampus()
        return now.date.toString() == block.date && now.minuteOfDay < block.endMinute &&
            AccountStore().activeAccountId() == account && ReminderStore.isEnabled(ReminderKind.SWIPE)
    }

    private suspend fun ask(context: Context, account: String, block: Block): Verdict = withContext(Dispatchers.IO) {
        // 小组件已经查到刷上了，不再问
        if (AttendanceWidgetSync.todaySwipe(context, block.date, account)?.let { block.covers(it.minuteOfDay) } == true) {
            return@withContext Verdict.SWIPED
        }
        val today = LocalDate.parse(block.date)
        // 假期表拿不到、或者只有去年的，分不清今天是不是放假
        val holidays = HolidayApi.getHolidayDates(DataCache(context, account))
        if (!SwipeReminderRules.coversYear(holidays.keys, today)) return@withContext Verdict.UNKNOWN
        if (today in holidays) return@withContext Verdict.NOT_TRACKED

        // 记上这次尝试：没问到时小组件的自动补查也跟着歇五分钟，不接着再问
        AttendanceWidgetSync.recordAttempt(context, System.currentTimeMillis())
        val outcome = AttendanceCheck(context, requestTime = Long.MAX_VALUE).run(DemoOptions.generation, account)
        val site = outcome.site ?: return@withContext Verdict.UNKNOWN
        val first = SwipeReminderRules.judge(block, nowOnCampus().minuteOfDay, outcome.streams, records = null)
        if (first == Verdict.SWIPED || first == Verdict.TOO_LATE || outcome.streams == null) return@withContext first

        // 今天没有刷卡：再拿近四周的记录，看今天是不是已经有考勤结果、这门课平时是不是刷卡的
        val since = today.minus(SwipeReminderRules.EVIDENCE_DAYS, DateTimeUnit.DAY).toString()
        DemoOptions.normalOperation {
            val api = AttendanceApi(site)
            val records = api.getWaterRecords(startDate = since, endDate = block.date)
            val streams = api.getStreams(since, block.date)
            SwipeReminderRules.judge(block, nowOnCampus().minuteOfDay, streams, records)
        }
    }

    private val LocalDateTime.minuteOfDay: Int get() = hour * 60 + minute
}

class SwipeReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        try {
            SwipeReminders.check(applicationContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 出错也要往下排，不然后面的课就都不提醒了
            Log.w(TAG, "本轮检查失败", e) // l10n-ignore
        }
        SwipeReminders.sync(applicationContext, fromWorker = true)
        return Result.success()
    }
}

/** 到点的闹钟：重排时发现有课到点了，会立刻加急去问。 */
class SwipeReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        SwipeReminders.requestSync(context).invokeOnCompletion { pending.finish() }
    }
}
