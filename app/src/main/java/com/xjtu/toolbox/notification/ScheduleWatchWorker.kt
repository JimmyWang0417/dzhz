package com.xjtu.toolbox.notification

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * 后台盯课表：被调课了、考试快到了，就发一条通知。判定在共享的 [ReminderChecks.schedule]，这里只管排程。
 *
 * 周期 4 小时、弹性 1 小时，没网 / 电量低 / 存储紧张不跑，不申请忽略电池优化、不用精确闹钟、不拉前台服务：
 * 课表变更和考试倒计时都不是按分钟算的事，跟着系统的批次跑就够。
 */
class ScheduleWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        withContext(Dispatchers.IO) {
            val generation = com.xjtu.toolbox.dev.DemoOptions.generation
            HeadlessSessions.manager() ?: return@withContext
            com.xjtu.toolbox.dev.DemoOptions.normalOperation {
                if (generation == com.xjtu.toolbox.dev.DemoOptions.generation) ReminderChecks(AndroidReminderHost(applicationContext)).schedule()
            }
        }
        Result.success()
    } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("ScheduleWatch", "本轮检查失败：${e.message}") // l10n-ignore
        Result.retry()
    }
}

object ScheduleWatchScheduler {
    private val UNIQUE = CampusWatch.TIMETABLE.workName

    fun apply(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!ReminderStore.isEnabled(ReminderKind.SCHEDULE) || !HeadlessSessions.hasAccount()) {
            wm.cancelUniqueWork(UNIQUE)
            return
        }

        val request = PeriodicWorkRequestBuilder<ScheduleWatchWorker>(
            CampusWatch.TIMETABLE.intervalHours, TimeUnit.HOURS,
            1, TimeUnit.HOURS,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .setRequiresBatteryNotLow(true)
                    .setRequiresStorageNotLow(true)
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
