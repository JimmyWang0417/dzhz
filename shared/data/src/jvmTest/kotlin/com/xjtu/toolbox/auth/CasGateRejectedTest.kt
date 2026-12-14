package com.xjtu.toolbox.auth

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** [CasGate] 的「拒过的密码不再交」：按账号 + 密码认，换密码或用户确认后放行。 */
class CasGateRejectedTest {
    @AfterTest
    fun reset() {
        CasGate.forgetRejected("2200000001")
        CasGate.forgetRejected("2200000002")
    }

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
        CasGate.forgetRejected("2200000001")
        assertNull(CasGate.blockedReason("2200000001" to "same"))
    }
}
