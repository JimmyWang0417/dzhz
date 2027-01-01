package com.xjtu.toolbox.plugin

import java.net.InetAddress
import java.net.UnknownHostException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import okhttp3.Dns

class DesktopPluginDnsTest {
    @Test
    fun rejectsMixedAnswersAndReturnsOnlyTheApprovedLookup() {
        val publicIp = InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1))
        val localIp = InetAddress.getByAddress(byteArrayOf(10, 0, 0, 1))
        var calls = 0
        val resolver = DesktopPluginDns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> = when (++calls) {
                1 -> listOf(publicIp)
                2 -> listOf(publicIp, localIp)
                else -> emptyList()
            }
        })
        assertEquals(listOf(publicIp), resolver.lookup("files.example.org"))
        repeat(2) {
            assertFailsWith<UnknownHostException> { resolver.lookup("files.example.org") }
        }
        assertEquals(3, calls)
    }
}
