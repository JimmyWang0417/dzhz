package com.xjtu.toolbox.ios

import com.xjtu.toolbox.plugin.PluginRepoUrlParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException

class IosPluginNetworkTest {
    @Test
    fun everySubscriptionHopChecksTheResolvedHost() = runTest {
        val checked = mutableListOf<String>()
        val first = "https://plugins.example.org/index.json"
        val next = PluginRepoUrlParser.resolveRedirectHttpsUrl(first, "https://cdn.example.org/index.json")
        suspend fun check(url: String) = checkedIosPluginUrl(url) { host ->
            checked += host
            val ip = if (host == "plugins.example.org") "1.1.1.1" else "10.1.2.3"
            checkIosPluginAddresses(ip)
        }
        assertEquals(first, check(first))
        assertFailsWith<IOException> { check(next) }
        assertEquals(listOf("plugins.example.org", "cdn.example.org"), checked)
    }

    @Test
    fun numericAddressChecksUseNetworkByteOrderWithoutConnecting() {
        for (ip in listOf(
            "127.0.0.1", "172.16.0.1", "192.168.1.1", "169.254.1.1", "100.64.0.1", "198.18.0.1",
            "::1", "fd00::1", "fe80::1", "::ffff:192.168.1.1", "64:ff9b::a00:1", "2001:db8::1",
        )) {
            assertFalse(checkIosPluginAddresses(ip), ip)
        }
        assertTrue(checkIosPluginAddresses("1.1.1.1"))
        assertTrue(checkIosPluginAddresses("2606:4700:4700::1111"))
    }
}
