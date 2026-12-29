package com.xjtu.toolbox.sports

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.ServiceCompat
import com.xjtu.toolbox.R
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.app.l10n.AppStrings

/** The school WebView owns positioning. This service never requests, reads or stores fixes. */
class RunKeepAliveService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var token: String? = null
    private var deadline = 0L

    /** 锁屏后 CPU 一睡，学校跑步页就停记轨迹。跟着这次跑步拿、跟着放，另有 [LIMIT_MS] 兜底。 */
    private var wakeLock: PowerManager.WakeLock? = null
    private val alarm = AlarmManager.OnAlarmListener { end() }
    private val checkLease = object : Runnable {
        override fun run() {
            if (token == null) return
            val remaining = deadline - SystemClock.elapsedRealtime()
            if (remaining <= 0 || !RunLease.precise(this@RunKeepAliveService) || !visible()) end()
            else main.postDelayed(this, minOf(remaining, 15_000L))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action.orEmpty()
        if (action.startsWith(STOP)) {
            RunLease.finish(action.removePrefix(STOP))
        } else if (RunLease.pending(action)) {
            val ready = try {
                check(RunLease.precise(this))
                val notification = notification(action)
                check(visible())
                ServiceCompat.startForeground(this, ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
                deadline = SystemClock.elapsedRealtime() + LIMIT_MS
                // A listener belongs to this process. It cannot relaunch the service after process death.
                checkNotNull(getSystemService(AlarmManager::class.java)).setExact(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP, deadline, CHANNEL, alarm, main,
                )
                token = action
                wakeLock = getSystemService(PowerManager::class.java)
                    ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:$CHANNEL")
                    ?.also { lock ->
                        lock.setReferenceCounted(false)
                        // 拿不到也照样跑，只是锁屏后可能断，得说一声
                        runCatching { lock.acquire(LIMIT_MS) }.onFailure { showBriefMessage(AppStrings.current.sportsRunKeepaliveWarn) }
                    }
                main.post(checkLease)
                true
            } catch (_: RuntimeException) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                false
            }
            if (ready) RunLease.activated(action, this) else RunLease.finish(action)
        }
        if (token == null) stopSelf(startId)
        return START_NOT_STICKY
    }

    private fun visible(): Boolean = getSystemService(NotificationManager::class.java)?.let {
        it.areNotificationsEnabled() &&
            (it.getNotificationChannel(CHANNEL)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE
    } == true

    private fun notification(owner: String): Notification {
        checkNotNull(getSystemService(NotificationManager::class.java)).createNotificationChannel(
            NotificationChannel(CHANNEL, AppStrings.current.sportsRunLiveTitle, NotificationManager.IMPORTANCE_LOW),
        )
        val stop = PendingIntent.getService(
            this, 0, Intent(this, RunKeepAliveService::class.java).setAction(STOP + owner),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle(AppStrings.current.sportsRunLiveTitle)
            .setContentText(AppStrings.current.sportsRunBgText)
            .setOngoing(true)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setDeleteIntent(stop)
            .addAction(Notification.Action.Builder(null, AppStrings.current.sportsRunStopBg, stop).build())
            .build()
    }

    private fun end() {
        token?.let(RunLease::finish)
    }

    internal fun shutdown() {
        token = null
        wakeLock?.let { runCatching { it.release() } }
        wakeLock = null
        main.removeCallbacks(checkLease)
        runCatching { getSystemService(AlarmManager::class.java)?.cancel(alarm) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) = end()
    override fun onTimeout(startId: Int, fgsType: Int) = end()

    override fun onDestroy() {
        end()
        super.onDestroy()
    }

    private companion object {
        const val ID = 3210
        const val CHANNEL = "sports_run"
        const val STOP = "stop:"
        const val LIMIT_MS = 3 * 60 * 60 * 1000L
    }
}
