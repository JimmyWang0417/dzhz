package com.xjtu.toolbox.account

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AccountRsaKeyTest {
    private val now = 10L * RSA_KEY_TTL_MS

    @Test
    fun keyWithinTtlIsReused() {
        val account = Account(accountId = "a", rsaPublicKey = "KEY", rsaKeyTime = now - RSA_KEY_TTL_MS + 1)
        assertEquals("KEY", account.freshRsaPublicKey(now))
    }

    @Test
    fun expiredUnstampedOrFutureKeyIsRefetched() {
        assertNull(Account(accountId = "a", rsaPublicKey = "KEY", rsaKeyTime = now - RSA_KEY_TTL_MS).freshRsaPublicKey(now))
        assertNull(Account(accountId = "a", rsaPublicKey = "KEY", rsaKeyTime = 0L).freshRsaPublicKey(now))
        assertNull(Account(accountId = "a", rsaPublicKey = "KEY", rsaKeyTime = now + 1).freshRsaPublicKey(now))
        assertNull(Account(accountId = "a", rsaPublicKey = null, rsaKeyTime = now).freshRsaPublicKey(now))
    }
}
