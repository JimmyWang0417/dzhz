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
 * 后台查新成绩（#428）：判定与游标在共享的 [ReminderChecks.grade]（游标与首页刷新共用 [GradeCursorStore]），
 * 这里只管排程。拿不到会话（要短信验证、密码失效）就直接结束这一轮，不重试。
 */
class GradeWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        withContext(Dispatchers.IO) {
            val generation = com.xjtu.toolbox.dev.DemoOptions.generation
            HeadlessSessions.manager() ?: return@withContext
            com.xjtu.toolbox.dev.DemoOptions.normalOperation {
                if (generation == com.xjtu.toolbox.dev.DemoOptions.generation) ReminderChecks(AndroidReminderHost(applicationContext)).grade()
            }
        }
        Result.success()
    } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("GradeWatch", "本轮检查失败：${e.message}") // l10n-ignore
        Result.retry()
    }
}

object GradeWatchScheduler {
    private val UNIQUE = CampusWatch.GRADES.workName

    /**
     * 6 小时一轮、弹性 1 小时：出分是低频事件，晚一两个小时知道无妨，没必要比课表、作业查得更勤；
     * 没网 / 电量低 / 存储紧张不跑。
     */
    fun apply(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!ReminderStore.isEnabled(ReminderKind.GRADE) || !HeadlessSessions.hasAccount()) {
            wm.cancelUniqueWork(UNIQUE)
            return
        }

        val request = PeriodicWorkRequestBuilder<GradeWatchWorker>(
            CampusWatch.GRADES.intervalHours, TimeUnit.HOURS,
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
