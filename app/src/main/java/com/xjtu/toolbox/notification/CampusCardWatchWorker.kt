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
 * 后台查校园卡余额（#606）：判定与去重在共享的 [ReminderChecks.campusCard]，
 * 这里只管排程。拿不到会话（要短信验证、密码失效）就直接结束这一轮，不重试。
 */
class CampusCardWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        withContext(Dispatchers.IO + com.xjtu.toolbox.auth.SilentReAuth()) { com.xjtu.toolbox.dev.DemoOptions.normalOperation { ReminderChecks(AndroidReminderHost(applicationContext)).campusCard() } }
        Result.success()
    } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) {
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("CampusCardWatch", "本轮检查失败：${e.message}") // l10n-ignore
        Result.retry()
    }
}

object CampusCardWatchScheduler {
    private const val UNIQUE = "campus_card_watch"

    /**
     * 4 小时一轮、弹性 1 小时：覆盖一日三餐后的余额变动，和课表、作业保持同频；
     * 没网 / 电量低 / 存储紧张不跑。
     */
    fun apply(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (!ReminderStore.isEnabled(ReminderKind.CAMPUS_CARD) || !HeadlessSessions.hasAccount()) {
            wm.cancelUniqueWork(UNIQUE)
            return
        }

        val request = PeriodicWorkRequestBuilder<CampusCardWatchWorker>(
            4, TimeUnit.HOURS,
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
