package com.xjtu.toolbox.update

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.xjtu.toolbox.XjtuApp
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 更新包的下载（#1262）。跟着进程走，不跟着弹窗走：弹窗收起、切到别的应用都继续下，
 * 进度由 [UpdateDownloadService] 放在通知栏。下完在前台就直接弹安装，不在前台先发通知，回来时再弹。
 *
 * 同一时间只有一个包。除 [state] 外都只在主线程调。放在 `:app`：前台服务和调安装器只有安卓有。
 */
object UpdateDownloads {
    sealed interface State {
        val info: AppUpdateInfo

        /** [quiet]：Wi-Fi 下提前下的，用户还没点过下载，不在界面和通知栏出现。 */
        data class Running(override val info: AppUpdateInfo, val percent: Int, val quiet: Boolean) : State

        data class Ready(override val info: AppUpdateInfo, val apk: File) : State

        data class Failed(override val info: AppUpdateInfo, val message: String) : State
    }

    private const val TAG = "UpdateDownloads"

    private val _state = MutableStateFlow<State?>(null)
    val state: StateFlow<State?> = _state.asStateFlow()

    private var job: Job? = null

    /** 下完还没弹过安装（当时不在前台，或等用户去开安装权限），回到前台时补上。 */
    private var installPending = false

    /** 用户点了下载。已经在下同一个包就接着用它；提前下好的直接安装。 */
    fun start(context: Context, info: AppUpdateInfo) {
        val app = context.applicationContext
        when (val now = _state.value?.takeIf { it.info.samePackage(info) }) {
            is State.Running -> {
                if (!now.quiet) return
                _state.value = now.copy(quiet = false)
                UpdateDownloadService.start(app)
                return
            }
            is State.Ready -> if (now.apk.isFile) return install(app)
            else -> Unit
        }
        launch(app, info, quiet = false)
        UpdateDownloadService.start(app)
    }

    /** 查到新版本时提前下好。只走不计费的 Wi-Fi，出错不提示：用户点下载时会接着下。 */
    fun prefetch(context: Context, info: AppUpdateInfo) {
        val app = context.applicationContext
        if (_state.value != null || info.verifiedSha256 == null || info.downloadUrl.isBlank() || !onFreeWifi(app)) return
        // 只有 PR 包才去读 GitHub 登录：普通更新不碰那份加密存储
        if (info.prNumber > 0 && SecureGithubSession.get().login.value == null) return
        launch(app, info, quiet = true)
    }

    /** 停止下载。已经下的那一截留着，再点下载时接着下。 */
    fun cancel() {
        job?.cancel()
        job = null
        installPending = false
        if (_state.value !is State.Ready) _state.value = null
    }

    /** 弹出系统安装界面；还没有安装权限就先去开，回来时自动继续。 */
    fun install(context: Context) {
        val app = context.applicationContext
        val ready = _state.value as? State.Ready ?: return
        if (!ready.apk.isFile) {
            // 安装包被系统清掉了：重新下
            _state.value = null
            start(app, ready.info)
            return
        }
        UpdateNotifications.cancelResult(app)
        runCatching {
            if (AppUpdater.canInstallPackages(app)) {
                installPending = false
                AppUpdater.install(app, ready.apk)
            } else {
                installPending = true
                AppUpdater.requestInstallPermission(app)
                showBriefMessage(AppStrings.current.updateAllowInstallHint)
            }
        }.onFailure {
            Log.w(TAG, "打不开安装界面", it) // l10n-ignore
            installPending = false
            showBriefMessage(AppStrings.current.updateCannotOpenInstaller)
        }
    }

    /** 应用回到前台（见 `AppForeground`）。 */
    internal fun onForeground(context: Context) {
        val app = context.applicationContext
        val ready = _state.value as? State.Ready ?: return
        if (installPending) {
            installPending = false
            // 通知被点过或划掉了，就是已经处理过，不再弹一次
            if (AppUpdater.canInstallPackages(app) && !UpdateNotifications.resultHandled(app)) install(app)
            return
        }
        // Dev 应用和 PR 包装的是另一个应用，装完这边还在运行：装好了就不再说「已下载」
        scope(app).launch {
            val installed = withContext(Dispatchers.IO) { isInstalled(app, ready.apk) }
            if (installed && _state.value == ready) _state.value = null
        }
    }

    private fun launch(app: Context, info: AppUpdateInfo, quiet: Boolean) {
        job?.cancel()
        installPending = false
        UpdateNotifications.cancelResult(app)
        _state.value = State.Running(info, percent = 0, quiet = quiet)
        job = scope(app).launch(Dispatchers.Main.immediate) {
            // 用户中途点了下载，这次就不再受 Wi-Fi 限制
            fun isQuiet() = (_state.value as? State.Running)?.quiet == true
            val mine = coroutineContext[Job]
            try {
                val apk = AppUpdater.download(
                    app,
                    info,
                    beforeRequest = { if (isQuiet() && !onFreeWifi(app)) throw LeftWifi() },
                ) { progress ->
                    val percent = (progress * 100).toInt().coerceIn(0, 100)
                    val now = _state.value
                    if (mine?.isActive == true && now is State.Running && now.info == info && now.percent != percent) {
                        _state.compareAndSet(now, now.copy(percent = percent))
                    }
                }
                val byUser = !isQuiet()
                _state.value = State.Ready(info, apk)
                if (byUser) onReady(app, info, apk)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 已经取消、别的下载接手了：这次的失败与现在的状态无关
                ensureActive()
                Log.w(TAG, "下载更新失败：${info.version}", e) // l10n-ignore
                if (isQuiet()) {
                    _state.value = null
                } else {
                    val message = FriendlyError.of(e, AppStrings.current.updateDownloadAction)
                    _state.value = State.Failed(info, message)
                    if (inForeground()) showBriefMessage(message) else UpdateNotifications.showFailed(app, info)
                }
            }
        }
    }

    private fun onReady(app: Context, info: AppUpdateInfo, apk: File) {
        if (inForeground()) {
            install(app)
        } else {
            installPending = true
            UpdateNotifications.showReady(app, info, apk)
        }
    }

    /**
     * 现在弹得出安装界面。进程级生命周期在按 Home 后还有 700ms 停在前台，这段时间系统已经不让弹了，
     * 弹了也没有报错，所以再问一次系统自己是不是真在前台。
     */
    private fun inForeground(): Boolean {
        if (!ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return false
        val process = ActivityManager.RunningAppProcessInfo().also(ActivityManager::getMyMemoryState)
        return process.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private fun scope(app: Context) = (app as XjtuApp).applicationScope

    /** 连着 Wi-Fi，且系统没把它标成按流量计费（手机热点会）。 */
    @SuppressLint("MissingPermission")
    private fun onFreeWifi(app: Context): Boolean {
        val manager = app.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = manager.activeNetwork?.let(manager::getNetworkCapabilities) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun isInstalled(app: Context, apk: File): Boolean = runCatching {
        val archive = app.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return false
        val current = app.packageManager.getPackageInfo(archive.packageName, 0)
        archive.versionName == current.versionName && archive.longVersionCode == current.longVersionCode
    }.getOrDefault(false)

    /** 提前下载途中离开了 Wi-Fi。 */
    private class LeftWifi : IllegalStateException(AppStrings.current.updateLeftWifi)
}
