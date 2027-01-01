package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.xjtu.toolbox.ui.l10n.CommonStrings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** [Blocked]：系统不会再弹授权窗口，只能去系统设置里打开。 */
enum class PermissionResult { Granted, Denied, Blocked }

/** 一项要用户当面答应的系统权限。各端只管问系统、打开设置；拒绝之后页面怎么说、给什么按钮见 [PermissionGate]。 */
interface SystemPermission {
    fun granted(): Boolean

    /** 返回的函数每调一次就向系统要一次。 */
    @Composable
    fun rememberRequest(): suspend () -> PermissionResult

    /** 系统设置里本应用那一页。 */
    fun openSettings()
}

/** 页面上一项权限的状态。从系统设置里打开权限再回来，[result] 会自己变成已授权。 */
@Stable
class PermissionGate internal constructor(
    private val permission: SystemPermission,
    private val scope: CoroutineScope,
    private val request: suspend () -> PermissionResult,
) {
    /** null 是还没有答复。 */
    var result: PermissionResult? by mutableStateOf(if (permission.granted()) PermissionResult.Granted else null)
        private set

    private var asking = false

    /** 正在问的时候再调不算。 */
    fun ask(onAnswer: (PermissionResult) -> Unit = {}) {
        if (asking) return
        asking = true
        scope.launch {
            try {
                request().let {
                    result = it
                    onAnswer(it)
                }
            } finally {
                asking = false
            }
        }
    }

    /** 被拒绝后那颗按钮上的字，点了调 [resolve]。 */
    val resolveText: String
        get() = if (result == PermissionResult.Blocked) CommonStrings.current.openSettings else CommonStrings.current.allowAgain

    /** 还能弹窗就再问一次，不能就打开系统设置。 */
    fun resolve() = if (result == PermissionResult.Blocked) permission.openSettings() else ask()

    internal fun recheck() {
        if (permission.granted()) result = PermissionResult.Granted
    }
}

@Composable
fun rememberPermissionGate(permission: SystemPermission): PermissionGate {
    val scope = rememberCoroutineScope()
    val request by rememberUpdatedState(permission.rememberRequest())
    val gate = remember(permission) { PermissionGate(permission, scope) { request() } }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { gate.recheck() }
    return gate
}
