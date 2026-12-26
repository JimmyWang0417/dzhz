package com.xjtu.toolbox.agent

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
import androidx.annotation.MainThread
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.lang.ref.WeakReference

/** 系统绑定只表示用户允许使用实验模式。实际订阅仅在督学主动监听期间存在。 */
class StudyAccessibilityService : AccessibilityService() {
    private class Observation(val onPackage: (String) -> Unit, val onDisconnect: () -> Unit) {
        var lastTime = SystemClock.uptimeMillis()
    }

    private var observation: Observation? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        active?.get()?.disconnect()
        if (subscribe(false)) active = WeakReference(this)
    }

    private fun subscribe(enabled: Boolean): Boolean {
        try {
            val info = serviceInfo ?: return false
            info.eventTypes = if (enabled) TYPE_WINDOW_STATE_CHANGED else 0
            serviceInfo = info
            return true
        } catch (_: RuntimeException) {
            // 系统可能在检查和修改订阅之间撤销连接。
            return false
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val observer = observation ?: return
        if (event.eventType != TYPE_WINDOW_STATE_CHANGED) return
        // eventTime 与 uptimeMillis 同源。丢弃订阅前、乱序及主线程阻塞期间积压的事件。
        val time = event.eventTime
        if (time <= observer.lastTime || SystemClock.uptimeMillis() - time !in 0L..2_000L) return
        observer.lastTime = time
        val name = event.packageName?.toString() ?: return
        if (name.isNotBlank()) observer.onPackage(name)
    }

    override fun onInterrupt() = Unit

    private fun disconnect() {
        if (active?.get() === this) active = null
        val previous = observation
        observation = null
        previous?.onDisconnect?.invoke()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    companion object {
        private var active by mutableStateOf<WeakReference<StudyAccessibilityService>?>(null)
        val connected: Boolean get() = active?.get() != null

        /** 仅允许一个督学会话。连接不可用时立即通知调用方停止。返回的取消函数也在主线程调用。 */
        @MainThread
        fun observe(onPackage: (String) -> Unit, onDisconnect: () -> Unit): () -> Unit {
            val service = active?.get()
            if (service == null || service.observation != null) {
                onDisconnect()
                return {}
            }
            val observer = Observation(onPackage, onDisconnect)
            service.observation = observer
            if (!service.subscribe(true)) {
                service.disconnect()
                return {}
            }
            return {
                if (service.observation === observer) {
                    service.observation = null
                    if (!service.subscribe(false)) service.disconnect()
                }
            }
        }
    }
}
