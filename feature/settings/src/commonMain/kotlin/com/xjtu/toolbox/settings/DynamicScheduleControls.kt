package com.xjtu.toolbox.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlinx.coroutines.CancellationException

/** 通知权限与用户开关分开维护。权限回调只能完成发起它的那次操作。 */
class DynamicScheduleControls(
    enabled: Boolean,
    walkHint: Boolean,
    private val saveEnabled: (Boolean) -> Unit,
    private val saveWalkHint: (Boolean) -> Unit,
    private val notify: (String) -> Unit = ::showBriefMessage,
) {
    var enabled by mutableStateOf(enabled)
        private set
    var walkHint by mutableStateOf(walkHint)
        private set
    private var pending: Any? = null
    val waitingForPermission get() = pending != null

    fun changeWalkHint(value: Boolean) {
        if (save { saveWalkHint(value) }) walkHint = value
    }

    /** 系统启动器恢复未决请求时只重建回执，不再次申请权限。 */
    fun restorePermissionRequest() {
        if (!enabled && pending == null) pending = Any()
    }

    /** 生命周期绑定的系统启动器每次只能挂起一个请求。 */
    fun finishPermission(granted: Boolean?) {
        if (pending == null) return
        pending = null
        when (granted) {
            true -> commit(true)
            false -> notify(SettingsStrings.current.dynamicSchedulePermissionDenied)
            null -> Unit
        }
    }

    /** null 表示页面退出、请求取消，不等同于用户拒绝。 */
    fun changeEnabled(value: Boolean, canPost: Boolean, ask: ((Boolean?) -> Unit) -> Unit) {
        if (!value || canPost) {
            pending = null
            commit(value)
            return
        }
        if (waitingForPermission) return
        val request = Any()
        pending = request
        fun finish(granted: Boolean?) {
            if (pending === request) finishPermission(granted)
        }
        try {
            ask(::finish)
        } catch (cancelled: CancellationException) {
            finish(null)
            throw cancelled
        } catch (_: Exception) {
            finish(null)
            notify(SettingsStrings.current.dynamicSchedulePermissionAskFailed)
        }
    }

    private fun commit(value: Boolean) {
        if (save { saveEnabled(value) }) enabled = value
    }

    private inline fun save(write: () -> Unit): Boolean = try {
        write()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        notify(SettingsStrings.current.dynamicScheduleSaveFailed)
        false
    }
}
