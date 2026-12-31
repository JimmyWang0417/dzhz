package com.xjtu.toolbox.agent

import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.xjtu.toolbox.R
import com.xjtu.toolbox.notification.AppNotificationChannels
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import com.xjtu.toolbox.util.RequestCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.xjtu.toolbox.app.l10n.AppStrings

internal fun Intent.confirmedStudyTargets(stored: Set<String>): Set<String>? =
    getStringArrayListExtra(StudyReminderService.EXTRA_TARGETS)?.toSet()
        ?.takeIf { it.isNotEmpty() && it == stored }

/** 只由前台设置页启动。进程结束即结束本次督学，不开机自启。 */
class StudyReminderService : Service(), SavedStateRegistryOwner {
    override val lifecycle = LifecycleRegistry(this)
    private val registry = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = registry.savedStateRegistry
    private var bubble: ComposeView? = null

    override fun onCreate() {
        super.onCreate()
        registry.performRestore(null)
        lifecycle.currentState = Lifecycle.State.RESUMED
        // 关闭小岱后设置里的停止入口也没了，督学跟着一起停
        lifecycleScope.launch {
            val settings = SettingsStore()
            snapshotFlow { settings.agentEnabled }.first { !it }
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == STOP) {
            stopSelf()
        } else if (!running) {
            val targets = intent.confirmedStudyTargets(studyTargets())
            // 点击到服务收到请求之间也可能自动同步。名单不一致时拒绝启动，不接管新名单。
            if (targets == null) {
                showBriefMessage(AppStrings.current.agentStudyAppsChanged)
                stopSelf()
                return START_NOT_STICKY
            }
            val experimental = intent.getBooleanExtra(EXTRA_ACCESSIBILITY, false)
            if (studyAccess(experimental) != StudyAccess.READY) {
                stopSelf()
                return START_NOT_STICKY
            }
            lifecycleScope.launch {
                try {
                    startNotification()
                    usingAccessibility = experimental
                    activeTargets = targets
                    val reminder = StudyReminder(targets)
                    if (experimental) monitorWindows(reminder) else monitorUsage(reminder)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: RuntimeException) {
                    showBriefMessage(AppStrings.current.agentStudyStoppedHint)
                } finally {
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun startNotification() {
        val stop = PendingIntent.getService(
            this, RequestCodes.STUDY_STOP, Intent(this, javaClass).setAction(STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(this, AppNotificationChannels.CHANNEL_STUDY)
            .setSmallIcon(R.drawable.ic_notification_app)
            .setContentTitle(AppStrings.current.agentStudyRunningTitle)
            .setContentText(AppStrings.current.agentStudyRunningText)
            .setContentIntent(stop)
            .setDeleteIntent(stop)
            .setSilent(true)
            .setOngoing(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, 3213, notification, type)
    }

    private fun unlocked() = getSystemService(PowerManager::class.java)?.isInteractive == true &&
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false

    private fun watchScreen(reminder: StudyReminder, reset: (Boolean) -> Unit): BroadcastReceiver {
        val screen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                reminder.clearForeground()
                hideBubble()
                reset(intent.action != Intent.ACTION_SCREEN_OFF && unlocked())
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screen, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        return screen
    }

    private suspend fun monitorWindows(reminder: StudyReminder) {
        // 不传递、排队或存储包名。锁屏时立即取消订阅，解锁后只接受新事件。
        val changes = Channel<Unit>(Channel.CONFLATED)
        var unsubscribe: (() -> Unit)? = null
        val screen = watchScreen(reminder) {
            unsubscribe?.invoke()
            unsubscribe = null
            changes.trySend(Unit)
        }
        try {
            while (studyAccess(experimental = true) == StudyAccess.READY) {
                if (unlocked() && unsubscribe == null) {
                    unsubscribe = StudyAccessibilityService.observe(
                        onPackage = { name ->
                            if (unlocked()) {
                                reminder.resumed(name)
                                changes.trySend(Unit)
                            }
                        },
                        onDisconnect = { changes.close() },
                    )
                }
                // 事件直接唤醒。超时只检查权限和气泡到期，不根据过时的窗口再发提醒。
                val change = withTimeoutOrNull(if (bubble == null) 10_000L else 1_000L) {
                    changes.receiveCatching()
                }
                if (change?.isClosed == true || !StudyAccessibilityService.connected) return
                if (!unlocked()) {
                    reminder.clearForeground()
                    hideBubble()
                } else if (change != null || bubble != null) {
                    updateBubble(reminder)
                }
            }
        } finally {
            unsubscribe?.invoke()
            changes.close()
            unregisterReceiver(screen)
        }
    }

    private suspend fun monitorUsage(reminder: StudyReminder) {
        val usage = getSystemService(UsageStatsManager::class.java) ?: return
        // 两次查询之间也可能锁屏再解锁。从解锁时刻重新计时。
        var since: Long? = if (unlocked()) System.currentTimeMillis() else null
        val screen = watchScreen(reminder) { active ->
            since = if (active) System.currentTimeMillis() else null
        }
        try {
            while (studyAccess(experimental = false) == StudyAccess.READY) {
                val now = System.currentTimeMillis()
                val from = since
                if (!unlocked()) {
                    since = null
                    reminder.clearForeground()
                } else if (from == null || now - from !in 0L..30_000L) {
                    // 首次解锁、校时或长时间挂起都不补查。
                    since = now
                    reminder.clearForeground()
                } else if (now > from) {
                    val events = withContext(Dispatchers.IO) { usage.queryEvents(from, now) }
                    // 等待系统返回时发生了锁屏，丢弃整批并保留广播更新的起点。
                    if (from != since || !unlocked()) continue
                    since = now
                    applyUsageEvents(reminder, events)
                }
                updateBubble(reminder)
                // 平时每十秒查一次，气泡在场时加快，以便离开应用就收起。
                delay(if (bubble == null) 10_000L else 1_000L)
            }
        } finally {
            unregisterReceiver(screen)
        }
    }

    private fun applyUsageEvents(reminder: StudyReminder, events: UsageEvents?) {
        if (events == null) return reminder.clearForeground()
        val event = Event()
        while (events.hasNextEvent() && events.getNextEvent(event)) {
            when (event.eventType) {
                Event.ACTIVITY_RESUMED -> reminder.resumed(event.packageName)
                Event.ACTIVITY_PAUSED -> reminder.paused(event.packageName)
                Event.SCREEN_NON_INTERACTIVE, Event.KEYGUARD_SHOWN -> reminder.clearForeground()
            }
        }
    }

    private fun updateBubble(reminder: StudyReminder) {
        val message = reminder.message(SystemClock.elapsedRealtime())
        if (message == null) hideBubble()
        else if (bubble == null) showBubble(message, reminder)
    }

    private fun showBubble(message: String, reminder: StudyReminder) {
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return
        val window = createDisplayContext(display).createWindowContext(LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        val manager = window.getSystemService(WindowManager::class.java) ?: return
        val params = LayoutParams(
            LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.TYPE_APPLICATION_OVERLAY,
            LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            y = (window.resources.displayMetrics.density * 96).toInt()
        }
        val view = ComposeView(window).apply {
            setViewTreeLifecycleOwner(this@StudyReminderService)
            setViewTreeSavedStateRegistryOwner(this@StudyReminderService)
            setContent {
                XJTUToolBoxTheme(applySystemBars = false) {
                    StudyBubble(message) {
                        reminder.dismiss()
                        hideBubble()
                    }
                }
            }
        }
        manager.addView(view, params)
        bubble = view
        view.translationX = 48 * window.resources.displayMetrics.density
        view.animate().translationX(0f).setDuration(250).start()
    }

    private fun hideBubble() {
        val view = bubble ?: return
        bubble = null
        view.animate().cancel()
        try {
            view.context.getSystemService(WindowManager::class.java)?.removeView(view)
        } catch (_: IllegalArgumentException) {
            // 系统撤回悬浮窗权限时，窗口可能已经被移除。
            view.disposeComposition()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) = stopSelf()

    override fun onDestroy() {
        activeTargets = null
        usingAccessibility = false
        lifecycle.currentState = Lifecycle.State.DESTROYED
        hideBubble()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        internal const val EXTRA_TARGETS = "study.targets"
        internal const val EXTRA_ACCESSIBILITY = "study.accessibility"
        internal var usingAccessibility = false
            private set
        private const val STOP = "study.stop"
        val running: Boolean get() = activeTargets != null
        internal var activeTargets by mutableStateOf<Set<String>?>(null)
            private set
    }
}
