package com.xjtu.toolbox.update

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 下载更新包期间的前台服务：在通知栏显示进度，让切出应用后继续下。下载本身在 [UpdateDownloads]，
 * 这个服务起不来时照样下，只是没有通知，切出去久了可能被系统停掉。
 */
class UpdateDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL -> UpdateDownloads.cancel()
            ACTION_RESUME -> intent.getStringExtra(EXTRA_INFO)
                ?.let { runCatching { AppJson.decodeFromString<AppUpdateInfo>(it) }.getOrNull() }
                ?.let { UpdateDownloads.start(this, it) }
        }
        // 从通知点「继续」是按前台服务起的，不管还有没有要下的都得先挂上通知
        try {
            ServiceCompat.startForeground(
                this, UpdateNotifications.PROGRESS_ID, UpdateNotifications.progress(this, UpdateDownloads.state.value),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (watching == null) watching = scope.launch { watch() }
        return START_NOT_STICKY
    }

    private suspend fun watch() {
        // 系统对通知更新有频率限制，太快会被丢掉：半秒一次，中间的自动合并，最后一个状态总会收到
        UpdateDownloads.state.collect { state ->
            if (state !is UpdateDownloads.State.Running) {
                finish()
                return@collect
            }
            @Suppress("MissingPermission")
            runCatching {
                NotificationManagerCompat.from(this).notify(UpdateNotifications.PROGRESS_ID, UpdateNotifications.progress(this, state))
            }
            delay(500)
        }
    }

    private fun finish() {
        watching?.cancel()
        watching = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Android 15 起 dataSync 有每日时长上限，到点必须自己停。 */
    override fun onTimeout(startId: Int, fgsType: Int) = finish()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_CANCEL = "com.xjtu.toolbox.update.CANCEL"
        private const val ACTION_RESUME = "com.xjtu.toolbox.update.RESUME"
        private const val EXTRA_INFO = "info"

        /**
         * 用 startService：只在前台点下载时起，没有「5 秒内必须 startForeground」的约束，
         * 很快下完、服务还没起来就被停也不会崩。
         */
        internal fun start(context: Context) {
            runCatching { context.startService(Intent(context, UpdateDownloadService::class.java)) }
        }

        internal fun cancelIntent(context: Context): Intent =
            Intent(context, UpdateDownloadService::class.java).setAction(ACTION_CANCEL)

        /** 更新信息跟着通知走：进程被系统收掉后点「继续」也知道下哪个。 */
        internal fun resumeIntent(context: Context, info: AppUpdateInfo): Intent =
            Intent(context, UpdateDownloadService::class.java).setAction(ACTION_RESUME)
                // 更新说明可能很长，通知里带不下，也用不上
                .putExtra(EXTRA_INFO, AppJson.encodeToString(AppUpdateInfo.serializer(), info.copy(notes = "")))
    }
}
