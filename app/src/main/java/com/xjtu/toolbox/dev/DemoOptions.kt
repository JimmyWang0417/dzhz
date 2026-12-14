package com.xjtu.toolbox.dev

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.demo.DemoScheduleHost

internal object DemoOptions {
    const val LAUNCH_ID = "developer-options"
    private const val FILE = "developer_options"
    private data class State(val enabled: Boolean, val demo: Boolean, val added: Boolean = false)
    @Volatile private var restored = false
    @Volatile var schedule: DemoScheduleHost? = null
        private set
    private var state by mutableStateOf(State(false, false))
    @Volatile var generation: Long = 0
        private set
    @Volatile var modeToken: String = "initial"
        private set
    var openDeveloperPage by mutableStateOf(false)

    val enabled get() = state.enabled
    val demo get() = state.demo
    val added get() = state.added
    fun isActive() = schedule != null

    fun captureNormalSession(): () -> Boolean = captureSession(null)

    @Synchronized
    fun captureSession(demo: DemoScheduleHost?): () -> Boolean {
        val expected = generation
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        return {
            schedule === demo && generation == expected && com.xjtu.toolbox.account.AccountContext.switchEpoch == epoch
        }
    }

    suspend fun <T> normalOperation(block: suspend () -> T): T =
        com.xjtu.toolbox.auth.withSessionGuard(captureNormalSession(), block)

    @Synchronized
    fun restore(context: Context) {
        if (restored) return
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean("enabled", false)
        val demo = prefs.getBoolean("demo", false)
        modeToken = prefs.getString("mode_token", null) ?: "initial"
        schedule = if (demo) DemoScheduleHost() else null
        state = State(enabled, demo, demo || prefs.getBoolean("added", false))
        restored = true
    }

    fun unlock(context: Context): Boolean = save(context, state.copy(enabled = true))
    fun enter(context: Context): Boolean = state.added && save(context, state.copy(demo = true))
    fun exit(context: Context): Boolean = save(context, state.copy(demo = false))
    fun disable(context: Context): Boolean = save(context, state.copy(enabled = false))

    fun settings(context: Context): com.xjtu.toolbox.demo.DemoAccountSettings =
        object : com.xjtu.toolbox.demo.DemoAccountSettings {
            override val enabled get() = DemoOptions.enabled
            override val added get() = DemoOptions.added
            override val demo get() = DemoOptions.demo
            override fun unlock() = DemoOptions.unlock(context)
            override fun disable() = DemoOptions.disable(context)
            override fun add() = DemoOptions.enabled && save(context, state.copy(added = true))
            override fun select() = enter(context)
            override fun leave() = exit(context)
            override fun remove() = save(context, state.copy(added = false, demo = false))
        }

    @Synchronized
    private fun save(context: Context, next: State): Boolean {
        val previous = state
        val nextToken = if (previous.demo != next.demo) java.util.UUID.randomUUID().toString() else modeToken
        if (!context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", next.enabled).putBoolean("demo", next.demo).putBoolean("added", next.added)
                .putString("mode_token", nextToken).commit()
        ) return false
        if (previous.demo != next.demo) {
            schedule = if (next.demo) DemoScheduleHost() else null
            modeToken = nextToken
            generation++
        }
        state = next
        if (previous.demo != next.demo) {
            val app = context.applicationContext
            com.xjtu.toolbox.plugin.PluginOverlay.close()
            com.xjtu.toolbox.agent.AgentPendingPrompt.consume()
            com.xjtu.toolbox.nav.AgentSettingsRequest.consume()
            com.xjtu.toolbox.agent.ProactiveBubbleHost.clear()
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.cancel(app)
            if (next.demo) {
                com.xjtu.toolbox.widget.AttendanceWidgetSync.clearQuerying(app)
                com.xjtu.toolbox.notification.ReminderNotifier.clearForDemo(app)
            } else {
                com.xjtu.toolbox.notification.ReminderNotifier.restoreAfterDemo(app)
            }
            refreshWidgets(app)
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(app)
        }
        return true
    }

    /** 演示代数没变才发布。发布期间切号等在锁外（见 [com.xjtu.toolbox.auth.SessionManager.advanceSwitchEpoch]）：[publish] 里核对过的切号代数到发完都不会变。 */
    @Synchronized
    fun publishIfCurrent(expected: Long, publish: () -> Unit) {
        if (generation == expected) synchronized(com.xjtu.toolbox.account.AccountContext, publish)
    }

    fun refreshWidgets(context: Context, redrawOnly: Boolean = false) {
        com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false, refreshSmartWidget = false)
        com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false)
        com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(context)
        com.xjtu.toolbox.widget.SmartWidgetUpdater.requestUpdate(context, redrawOnly = redrawOnly)
    }
}
