package com.xjtu.toolbox.platform

import androidx.compose.runtime.Composable
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class PermissionGateTest {
    private class Permission(var granted: Boolean = false) : SystemPermission {
        var settingsOpened = 0
        override fun granted() = granted
        @Composable
        override fun rememberRequest(): suspend () -> PermissionResult = error("测试里直接给")
        override fun openSettings() { settingsOpened++ }
    }

    /** 永久拒绝之后系统不再弹窗，再申请没有任何反应：按钮要去系统设置，从那边打开权限回来要能接着用。 */
    @Test
    fun blockedPermissionGoesToSettingsInsteadOfAskingAgain() = runTest {
        val permission = Permission()
        var asked = 0
        var answer = PermissionResult.Denied
        val gate = PermissionGate(permission, this) { asked++; answer }

        gate.ask()
        testScheduler.advanceUntilIdle()
        answer = PermissionResult.Blocked
        gate.resolve()
        testScheduler.advanceUntilIdle()
        assertEquals(2, asked, "还能弹窗时再问一次")
        assertEquals(0, permission.settingsOpened)

        gate.resolve()
        testScheduler.advanceUntilIdle()
        assertEquals(2, asked)
        assertEquals(1, permission.settingsOpened)

        permission.granted = true
        gate.recheck()
        assertEquals(PermissionResult.Granted, gate.result)
    }
}
