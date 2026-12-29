package com.xjtu.toolbox

import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.xjtu.toolbox.archive.AppArchiveUx
import com.xjtu.toolbox.archive.WebDavSyncScheduler
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.auth.SessionKeepAlive
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.widget.SeatCancelActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 「App 到前台 / 退到后台」只认整个进程，不认某一个窗口。
 *
 * 以前挂在主界面的 onStart / onStop 上：一镜到底的独立页盖上来时主界面 onStop，会话保活跟着停，
 * 看教材、学堂久了回来更容易要重新登录；关掉独立页回到主界面又走一次 onStart，「打开 App」多记一次，
 * 学期总结里的打开次数和打开时段都偏高。进程级生命周期在窗口之间切换时不动（换窗口、转屏有 700ms 的缓冲）。
 */
internal class AppForeground(private val app: Context, private val scope: CoroutineScope) : DefaultLifecycleObserver {

    @Volatile
    private var lastForegroundSyncAtMs: Long = 0L

    override fun onStart(owner: LifecycleOwner) {
        SessionKeepAlive.start()
        // 从桌面卡片弹出来的确认框不是打开 App：下面这几笔都不记
        if (SeatCancelActivity.showing) return
        // 更新包在后台下完的，回来时弹出安装
        com.xjtu.toolbox.update.UpdateDownloads.onForeground(app)
        // 匿名遥测：仅用户明确同意后、且非 debug 构建才上报每天一条活跃记录；失败静默入队重试。
        com.xjtu.toolbox.telemetry.TelemetryRecorder.onAppForeground()
        scope.launch(Dispatchers.IO) { com.xjtu.toolbox.termreport.recordAppLaunch() }
        // 小岱「上次见还是十天前」：今天第一次回到前台时记下隔了几天
        scope.launch(Dispatchers.IO) { com.xjtu.toolbox.agent.ChatterFactsLoader.recordOpen() }
        scope.launch(Dispatchers.IO) {
            // 系统限频时会抛 IllegalStateException：这次不同步，下次进前台再来
            runCatching { com.xjtu.toolbox.shortcuts.LauncherShortcuts.sync(app) }
        }
        // 预热金标联盟一镜到底的能力探测：首次点击卡片不再付反射探测的钱
        scope.launch(Dispatchers.IO) { com.xjtu.toolbox.sharedview.KitOneTake.prewarm() }
        if (!DemoOptions.isActive() && !DemoOptions.demo) {
            scope.launch(Dispatchers.IO) { triggerForegroundSync() }
        }
    }

    override fun onStop(owner: LifecycleOwner) {
        SessionKeepAlive.stop()
        scope.launch(Dispatchers.IO) {
            runCatching { WebDavSyncScheduler.enqueueOneTimeFlush(app) }
        }
    }

    private suspend fun triggerForegroundSync() {
        val now = System.currentTimeMillis()
        if (now - lastForegroundSyncAtMs < MIN_FOREGROUND_SYNC_GAP_MS) return
        val syncStore = AppArchiveUx.createAndroidSyncStore(app)
        val state = syncStore.loadAutoSyncState()
        if (!syncStore.isConfigured() || !state.options.enabled || state.pausedAuth) return
        lastForegroundSyncAtMs = now
        try {
            val outcome = DemoOptions.normalOperation {
                AppArchiveUx.sharedAndroidSyncEngine(app, syncStore).syncNow(SyncTrigger.AUTO_APP_START)
            }
            syncStore.recordAutoSyncOutcome(outcome, System.currentTimeMillis())
            if (outcome is SyncOutcome.PausedAuthError) WebDavSyncScheduler.apply(app)
        } catch (_: StaleSessionOperation) {
            // 演示模式或账号已切换，跳过本次同步结果
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Log.w(TAG, "前台自动同步失败：${e.message}") // l10n-ignore
        }
    }

    companion object {
        private const val TAG = "AppForeground"
        private const val MIN_FOREGROUND_SYNC_GAP_MS = 2L * 60_000L

        fun install(app: Context, scope: CoroutineScope) {
            ProcessLifecycleOwner.get().lifecycle.addObserver(AppForeground(app, scope))
        }
    }
}
