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

    /** Dev 应用和 PR 测试包本来就是给开发用的：开发者选项一直在，不用连点版本号，也没有总开关。 */
    val ALWAYS_ON = com.xjtu.toolbox.BuildConfig.IS_DEV_APP || com.xjtu.toolbox.update.PrBuild.current != null

    val enabled get() = ALWAYS_ON || state.enabled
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
            com.xjtu.toolbox.notification.LibraryCountdownNotifier.cancel(app)
            if (next.demo) {
                com.xjtu.toolbox.widget.AttendanceWidgetSync.clearQuerying(app)
                com.xjtu.toolbox.notification.ReminderNotifier.clearForDemo(app)
            } else {
                com.xjtu.toolbox.notification.ReminderNotifier.restoreAfterDemo(app)
                com.xjtu.toolbox.notification.LibraryCountdownNotifier.syncFromStore(app)
            }
            refreshWidgets(app)
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(app)
            com.xjtu.toolbox.notification.StudySeatReminders.requestSync(app)
            com.xjtu.toolbox.notification.SwipeReminders.requestSync(app)
            com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(app)
        }
        return true
    }

    /** 演示代数没变才发布。发布期间切号等在锁外（见 [com.xjtu.toolbox.auth.SessionManager.advanceSwitchEpoch]）：[publish] 里核对过的切号代数到发完都不会变。 */
    @Synchronized
    fun publishIfCurrent(expected: Long, publish: () -> Unit) {
        if (generation == expected) synchronized(com.xjtu.toolbox.account.AccountContext, publish)
    }

    /**
     * 小组件专用：核对演示代数后在**锁外**发布，发布前后各核对一次（#1033）。
     *
     * Android 16 起 `updateAppWidget` 遇到带集合视图（setRemoteAdapter）的 RemoteViews，会在本进程同步回调
     * RemoteViewsService 的 `onDataSetChanged()` 并阻塞等它返回。持着这里或 AccountContext 的锁调用，回调线程
     * 再来拿同一把锁就互等，主线程随后进任何同步方法都卡住 → 启动 ANR。所以小组件不走 [publishIfCurrent]。
     *
     * 发布期间演示或账号切了，刚发出去的可能是旧画面：调 [onStale] 再排一次刷新盖掉（切换本身也会刷新小组件，
     * 这里兜住两边交错、旧的那次后到的情况）。发布前就已过期则什么都不发。
     */
    fun publishWidgetIfCurrent(expected: Long, onStale: () -> Unit, publish: () -> Unit) {
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        if (generation != expected) return
        publish()
        if (generation != expected || com.xjtu.toolbox.account.AccountContext.switchEpoch != epoch) onStale()
    }

    fun refreshWidgets(context: Context, redrawOnly: Boolean = false) {
        com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false, refreshSmartWidget = false)
        com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(context, refreshSmartWidget = false)
        com.xjtu.toolbox.widget.TodoWidgetUpdater.requestUpdate(context)
        com.xjtu.toolbox.widget.SmartWidgetUpdater.requestUpdate(context, redrawOnly = redrawOnly)
    }
}
