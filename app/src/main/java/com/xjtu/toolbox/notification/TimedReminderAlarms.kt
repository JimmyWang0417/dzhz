package com.xjtu.toolbox.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.XjtuApp
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.util.RequestCodes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * [TimedReminders]（场馆快开始、校车快发车）和 [ExamReminders]（考试）在安卓上的叫醒和通知，做法同 [StudySeatReminders]：
 * 闹钟管准时，WorkManager 兜底；[sync] 一次只跑一个，两边都到时一条也只发一次。
 */
internal object TimedReminderAlarms {
    private const val UNIQUE = "timed_reminder"
    private const val RETRY_PREFS = "timed_reminder_retry"
    private const val QUICK_RETRIES = 4
    private const val SLOW_RETRY_MS = 60 * 60_000L

    fun requestSync(context: Context): Job {
        val app = context.applicationContext as XjtuApp
        return app.applicationScope.launch { sync(app) }
    }

    /** 可以随便调：收掉别的账号的，到点的发掉，再按最近的一条重排。 */
    @Synchronized
    fun sync(context: Context) {
        val at = nextWakeup(context, System.currentTimeMillis())
        runCatching {
            if (at == null) return cancelWakeup(context)
            scheduleIdleWakeup(context, at, alarmIntent(context))
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<TimedReminderWorker>()
                    .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .build(),
            )
        }.onFailure { Log.w("TimedReminder", "到点提醒排期失败", it) } // l10n-ignore
    }

    /** 到点的发掉，返回下次该醒的时刻；null 是没有要等的。考试和校车、场馆各自兜住异常，一边出错不耽误另一边。 */
    internal fun nextWakeup(context: Context, now: Long): Long? = retrying(context, "sync", now) {
        if (DemoOptions.isActive()) return@retrying null
        val account = AccountStore().activeAccountId()
        ReminderNotifier.cancelTimedExcept(context, account)
        val exam = account?.let { syncExams(context, it, now) }
        val timed = retrying(context, "timed", now) { syncTimed(context, account) }
        listOfNotNull(exam, timed).minOrNull()
    }

    /** [block] 出错时过一刻钟再试，连着 [QUICK_RETRIES] 次都不行改为一小时一次，成功后重新算。次数存在本机：两次之间进程多半已经被杀。 */
    private fun retrying(context: Context, part: String, now: Long, planned: (retryMs: Long) -> Long? = { null }, block: () -> Long?): Long? {
        val result = runCatching(block)
        val failures = runCatching {
            val prefs = context.getSharedPreferences(RETRY_PREFS, Context.MODE_PRIVATE)
            val count = if (result.isSuccess) 0 else prefs.getInt(part, 0) + 1
            if (count != prefs.getInt(part, 0)) prefs.edit().putInt(part, count).apply()
            count
        }.getOrDefault(1)
        return result.getOrElse {
            Log.w("TimedReminder", "提醒排期失败：$part，第 $failures 次", it) // l10n-ignore
            val retryMs = if (failures < QUICK_RETRIES) ExamReminderPlan.RETRY_MS else SLOW_RETRY_MS
            listOfNotNull(now + retryMs, runCatching { planned(retryMs) }.getOrNull()).min()
        }
    }

    /** 校车、场馆到点的发掉，返回下次该醒的时刻。 */
    private fun syncTimed(context: Context, account: String?): Long? {
        BusRepeatWorker.sync(context, account)
        if (account == null || !ReminderNotifier.canPost(context)) return null
        TimedReminders.deliver(account) { ReminderNotifier.notifyTimed(context, account, it) }
        return TimedReminders.nextAt(account)
    }

    /**
     * 考试到点的响一次，已经在通知栏里的悄悄换成此刻的文字，改期、取消的撤掉。返回下次该醒的时刻。
     * 没有通知权限、渠道被关时不发也不算响过；重新打开时系统会叫醒 [TimedReminderReceiver]，补上还没开考的。
     */
    internal fun syncExams(context: Context, account: String, now: Long): Long? {
        val exams = ExamReminders(account)
        // 重试隔得再久，也不错过后面已经排好的时刻
        return retrying(context, "exam", now, planned = { exams.nextAt(now, it) }) {
            if (!ReminderStore.isEnabled(ReminderKind.SCHEDULE)) {
                ReminderNotifier.cancelExamsExcept(context, emptyList())
                return@retrying null
            }
            exams.refresh(DataCache(context, account), now)
            val notices = exams.notices(now)
            ReminderNotifier.cancelExamsExcept(context, notices)
            if (!ReminderNotifier.canPostExam(context)) return@retrying null
            var refused = 0
            for (notice in notices) {
                if (notice.due.isEmpty()) ReminderNotifier.updateExam(context, account, notice)
                else if (ReminderNotifier.notifyExam(context, account, notice)) exams.delivered(notice, now)
                else refused++
            }
            check(refused == 0) { "$refused 条考试通知没发出去" } // l10n-ignore
            exams.nextAt(now)
        }
    }

    private fun cancelWakeup(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, RequestCodes.TIMED_REMINDER_ALARM, Intent(context, TimedReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class TimedReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        TimedReminderAlarms.sync(applicationContext)
        return Result.success()
    }
}

/** 到点的闹钟，以及系统里重新打开通知或渠道时的广播；重启、换包后由 [XjtuApp] 启动时重排。 */
class TimedReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        TimedReminderAlarms.requestSync(context).invokeOnCompletion { pending.finish() }
    }
}
