package com.xjtu.toolbox.archive

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.Log
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** WebDAV 后台自动同步 Worker（顶层 CoroutineWorker，供 WorkManager 反射实例化）。 */
class WebDavSyncWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = try {
        withContext(Dispatchers.IO) {
            val app = applicationContext
            val syncStore = AppArchiveUx.createAndroidSyncStore(app)
            val state = syncStore.loadAutoSyncState()
            if (!syncStore.isConfigured() || !state.options.enabled || state.pausedAuth) {
                return@withContext Result.success()
            }
            val generation = DemoOptions.generation
            val outcome = DemoOptions.normalOperation {
                if (generation != DemoOptions.generation) return@normalOperation null
                AppArchiveUx.sharedAndroidSyncEngine(app, syncStore).syncNow(SyncTrigger.AUTO_BACKGROUND)
            } ?: return@withContext Result.success()
            syncStore.recordAutoSyncOutcome(outcome, System.currentTimeMillis())
            if (outcome is SyncOutcome.PausedAuthError) {
                WebDavSyncScheduler.apply(app)
            }
            if (outcome is SyncOutcome.Failed) Result.retry() else Result.success()
        }
    } catch (_: StaleSessionOperation) {
        Result.success()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "WebDAV 后台同步失败：${e.message}") // l10n-ignore
        Result.retry()
    }

    private companion object {
        const val TAG = "WebDavSync"
    }
}

/** WebDAV 自动同步 WorkManager 排程器（周期同步 + 退到后台时的单次补刷）。 */
object WebDavSyncScheduler {
    const val UNIQUE_PERIODIC = "webdav_auto_sync"
    const val UNIQUE_ONE_TIME = "webdav_auto_sync_flush"

    private const val MIN_PERIODIC_MINUTES = 15L
    private const val BACKOFF_MINUTES = 10L

    fun apply(context: Context) {
        val app = context.applicationContext ?: context
        val wm = WorkManager.getInstance(app)
        val syncStore = AppArchiveUx.createAndroidSyncStore(app)
        val state = syncStore.loadAutoSyncState()
        if (!syncStore.isConfigured() || !state.options.enabled || state.pausedAuth || state.options.intervalMinutes <= 0) {
            wm.cancelUniqueWork(UNIQUE_PERIODIC)
            wm.cancelUniqueWork(UNIQUE_ONE_TIME)
            return
        }
        val intervalMinutes = state.options.intervalMinutes.toLong().coerceAtLeast(MIN_PERIODIC_MINUTES)
        val request = PeriodicWorkRequestBuilder<WebDavSyncWorker>(intervalMinutes, TimeUnit.MINUTES)
            .setConstraints(buildConstraints(state.options.wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun enqueueOneTimeFlush(context: Context) {
        val app = context.applicationContext ?: context
        val syncStore = AppArchiveUx.createAndroidSyncStore(app)
        val state = syncStore.loadAutoSyncState()
        if (!syncStore.isConfigured() || !state.options.enabled || state.pausedAuth) return
        val request = OneTimeWorkRequestBuilder<WebDavSyncWorker>()
            .setConstraints(buildConstraints(state.options.wifiOnly))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(app).enqueueUniqueWork(UNIQUE_ONE_TIME, ExistingWorkPolicy.KEEP, request)
    }

    private fun buildConstraints(wifiOnly: Boolean): Constraints = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()
}
