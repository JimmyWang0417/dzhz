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
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.util.RequestCodes
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * [TimedReminders]（场馆快开始、校车快发车）在安卓上的叫醒和通知，做法同 [StudySeatReminders]：
 * 闹钟管准时，WorkManager 兜底；[sync] 一次只跑一个，两边都到时一条也只发一次。
 */
internal object TimedReminderAlarms {
    private const val UNIQUE = "timed_reminder"

    fun requestSync(context: Context): Job {
        val app = context.applicationContext as XjtuApp
        return app.applicationScope.launch { sync(app) }
    }

    /** 可以随便调：收掉别的账号的，到点的发掉，再按最近的一条重排。 */
    @Synchronized
    fun sync(context: Context) {
        runCatching {
            if (DemoOptions.isActive()) return cancelWakeup(context)
            val account = AccountStore().activeAccountId()
            ReminderNotifier.cancelTimedExcept(context, account)
            BusRepeatWorker.sync(context, account)
            if (account == null || !ReminderNotifier.canPost(context)) return cancelWakeup(context)
            TimedReminders.deliver(account) { ReminderNotifier.notifyTimed(context, account, it) }
            val at = TimedReminders.nextAt(account) ?: return cancelWakeup(context)
            scheduleIdleWakeup(context, at, alarmIntent(context))
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<TimedReminderWorker>()
                    .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .build(),
            )
        }.onFailure { Log.w("TimedReminder", "到点提醒排期失败", it) } // l10n-ignore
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

/** 到点的闹钟；重启、换包后由 [XjtuApp] 启动时重排。 */
class TimedReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        TimedReminderAlarms.requestSync(context).invokeOnCompletion { pending.finish() }
    }
}
