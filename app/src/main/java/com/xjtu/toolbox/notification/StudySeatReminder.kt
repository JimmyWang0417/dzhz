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
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.emptyroom.StudySeatStore
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * 「我坐这儿」的到点提醒：什么时候提醒、提醒什么在 [StudySeatRules]，这里只排唤醒、发通知。
 *
 * [sync] 可以随便调：按当前账号存着的那份重排，到点了就发，没有就撤。闹钟管准时，再排一个 WorkManager
 * 任务兜底（部分国产系统清后台会连带清闹钟）；两边都到时由 [StudySeatStore.claimReminder] 保证只发一次。
 */
internal object StudySeatReminders {
    private const val UNIQUE = "study_seat_reminder"

    fun requestSync(context: Context): Job {
        val app = context.applicationContext as XjtuApp
        return app.applicationScope.launch { sync(app) }
    }

    fun sync(context: Context) {
        runCatching {
            if (DemoOptions.isActive()) return cancelWakeup(context)
            val account = AccountStore().activeAccountId()
            StudySeatStore.sweep(account)
            // 没有通知权限就先不领、也不排：领了发不出去，这一次就白白用掉了。给了权限后下次重排再接上
            val canPost = ReminderNotifier.canPost(context)
            if (canPost) StudySeatStore.claimReminder(account)?.let { seat ->
                val (title, text) = StudySeatRules.reminderText(seat, nowOnCampus())
                ReminderNotifier.notifyStudySeat(context, title, text)
            }
            // 发完再读一次：发的同时可能正好换了一间
            val seat = StudySeatStore.current(account)
            // 取消了、换了一间、换了账号：已经弹出来的那条说的不是现在这间，收掉
            ReminderNotifier.cancelStudySeatExcept(context, seat?.let { StudySeatRules.reminderText(it, nowOnCampus()).first })
            if (!canPost) return cancelWakeup(context)
            val at = seat?.let { StudySeatRules.remindAt(it, nowOnCampus()) } ?: return cancelWakeup(context)
            scheduleIdleWakeup(context, at, alarmIntent(context))
            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE, ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<StudySeatReminderWorker>()
                    .setInitialDelay((at - System.currentTimeMillis()).coerceAtLeast(0L), TimeUnit.MILLISECONDS)
                    .build(),
            )
        }.onFailure { Log.w("StudySeat", "自习提醒排期失败", it) } // l10n-ignore
    }

    private fun cancelWakeup(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(alarmIntent(context))
        WorkManager.getInstance(context).cancelUniqueWork(UNIQUE)
    }

    private fun alarmIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, RequestCodes.STUDY_SEAT_ALARM, Intent(context, StudySeatReminderReceiver::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
}

class StudySeatReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        StudySeatReminders.sync(applicationContext)
        return Result.success()
    }
}

/** 到点的闹钟；重启、换包后由 [XjtuApp] 启动时的 [StudySeatReminders.requestSync] 重排。 */
class StudySeatReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        StudySeatReminders.requestSync(context).invokeOnCompletion { pending.finish() }
    }
}
