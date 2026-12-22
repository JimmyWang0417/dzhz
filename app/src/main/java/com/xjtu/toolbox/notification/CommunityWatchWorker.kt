package com.xjtu.toolbox.notification

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.community.CommunityActivityKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * 后台看社区：自己的帖子被别人回复、任意帖子里被 @，就投进消息收纳（#236）。判定在共享的
 * [ReminderChecks.community]，这里只管排程。没登录、没网、被限流都静默跳过：不退避重试、不弹通知、不建基线。
 */
class CommunityWatchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        withContext(Dispatchers.IO) { ReminderChecks(AndroidReminderHost(applicationContext)).community() }
        return Result.success()
    }
}

object CommunityWatchScheduler {
    private const val UNIQUE = CommunityWatch.NAME

    internal fun enabledKinds(): Set<CommunityActivityKind> =
        CommunityActivityKind.entries.filterTo(mutableSetOf()) { ReminderStore.isEnabled(it.reminder) }

    fun apply(context: Context) {
        val app = context.applicationContext
        val wm = WorkManager.getInstance(app)
        if (enabledKinds().isEmpty()) {
            wm.cancelUniqueWork(UNIQUE)
            return
        }

        val request = PeriodicWorkRequestBuilder<CommunityWatchWorker>(
            CommunityWatch.INTERVAL_MS, TimeUnit.MILLISECONDS,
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
