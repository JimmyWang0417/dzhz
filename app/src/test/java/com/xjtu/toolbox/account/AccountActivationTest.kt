package com.xjtu.toolbox.account

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountActivationTest {
    @Test
    fun `publication requires the same committed account and generation`() {
        val original = AccountActivation("account-a", 7)
        assertTrue(original.matches(AccountActivation("account-a", 7)))
        assertFalse(original.matches(AccountActivation("account-b", 8)))
        assertFalse(original.matches(AccountActivation("account-a", 9)))
        assertFalse(original.matches(null))
    }
}
