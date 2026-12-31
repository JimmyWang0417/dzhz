package com.xjtu.toolbox.auth

import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [CasGate] 的「拒过的密码不再交」：按账号 + 密码认，换密码或用户确认后放行。 */
class CasGateRejectedTest {
    @BeforeTest
    @AfterTest
    fun reset() = CasGate.resetForTest()

    @Test
    fun rejectedPairIsBlockedOtherPasswordsAndAccountsAreNot() {
        CasGate.markRejected("2200000001", "wrong")

        assertNotNull(CasGate.blockedReason("2200000001" to "wrong"), "同一组再交要拦下")
        assertFailsWith<CasGate.ThrottledException> { CasGate.withCredentialPost("2200000001" to "wrong", sameFlow = true) { } }

        assertNull(CasGate.blockedReason("2200000001" to "fixed"), "换了密码放行")
        assertNull(CasGate.blockedReason("2200000002" to "wrong"), "别的账号不受影响")
        assertEquals(1, CasGate.withCredentialPost("2200000001" to "fixed", sameFlow = true) { 1 })
    }

    @Test
    fun userConfirmationReleasesTheAccount() {
        CasGate.markRejected("2200000001", "same")
        assertTrue(CasGate.confirmByUser("2200000001", "same"))
        assertNull(CasGate.blockedReason("2200000001" to "same"))
    }

    @Test
    fun `刚确认过又被拒的同一组不再放行，换一组可以`() {
        assertTrue(CasGate.confirmByUser("2200000001", "wrong"))
        CasGate.markRejected("2200000001", "wrong")

        assertFalse(CasGate.confirmByUser("2200000001", "wrong"), "再点一次登录不该把同一个错密码再交一遍")
        assertNotNull(CasGate.blockedReason("2200000001" to "wrong"))

        assertTrue(CasGate.confirmByUser("2200000001", "another"))
        CasGate.markRejected("2200000001", "another")
        assertFalse(CasGate.confirmByUser("2200000001", "wrong"), "中间换过一组，原来那组也还是错的")
    }

    @Test
    fun `登录成功后标记全部清掉`() {
        CasGate.confirmByUser("2200000001", "old")
        CasGate.markRejected("2200000001", "old")
        CasGate.recordSuccess("2200000001")

        assertNull(CasGate.blockedReason("2200000001" to "old"))
        assertTrue(CasGate.confirmByUser("2200000001", "old"))
    }

    @Test
    fun `会话层换回旧密码时，被拒过的旧密码仍不放行`() {
        val manager = SessionManager()
        manager.setCredentials("2200000001", "saved")
        CasGate.markRejected("2200000001", "saved")
        manager.setCredentials("2200000001", "typo", userConfirmed = true)
        CasGate.markRejected("2200000001", "typo")
        manager.setCredentials("2200000001", "saved")

        assertNotNull(CasGate.blockedReason(manager.credentials))
        assertFalse(manager.setCredentials("2200000001", "typo", userConfirmed = true))
    }
}
