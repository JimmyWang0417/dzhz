package com.xjtu.toolbox.main

import android.app.Application
import android.net.LinkProperties
import android.net.NetworkCapabilities
import android.net.RouteInfo
import com.xjtu.toolbox.main.DefaultNetworkCallback.Change
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DefaultNetworkCallbackTest {
    private val first = ShadowNetwork.newInstance(100)
    private val changes = mutableListOf<Pair<Change, Boolean>>()

    private fun capabilities(vpn: Boolean = false) = ShadowNetworkCapabilities.newInstance().also {
        val caps = shadowOf(it)
        caps.addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        caps.addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        if (vpn) caps.addTransportType(NetworkCapabilities.TRANSPORT_VPN)
    }

    private fun links(vararg dns: String) = LinkProperties().apply {
        interfaceName = "test0"
        setDnsServers(dns.map { InetAddress.getByName(it) })
    }

    private fun watcher(properties: LinkProperties = links()) =
        DefaultNetworkCallback(first, capabilities(), properties) { change, online -> changes += change to online }

    @Test
    fun sameNetworkDetectsVpnEnableDisableButIgnoresRegistrationAndDuplicateEvents() {
        val callback = watcher()
        callback.onAvailable(first)
        callback.onCapabilitiesChanged(first, capabilities())
        callback.onLinkPropertiesChanged(first, links())
        assertTrue(changes.isEmpty())
        repeat(2) { callback.onCapabilitiesChanged(first, capabilities(vpn = true)) }
        assertTrue(callback.vpnOnline)
        callback.onCapabilitiesChanged(first, capabilities())
        assertFalse(callback.vpnOnline)
        assertEquals(List(2) { Change.ROUTE to true }, changes)
    }

    @Test
    fun detectsDnsRoutesAndInterfaceChangesWithoutDependingOnOrder() {
        val callback = watcher(links("192.0.2.1", "192.0.2.2"))
        callback.onLinkPropertiesChanged(first, links("192.0.2.2", "192.0.2.1"))
        assertTrue(changes.isEmpty())
        callback.onLinkPropertiesChanged(first, links("192.0.2.3"))
        callback.onCapabilitiesChanged(first, capabilities(vpn = true))
        // Android 的公开 SDK 仅提供 RouteInfo 读取接口，测试使用模拟系统的网关构造器。
        val route = RouteInfo::class.java.getConstructor(InetAddress::class.java)
        fun via(vararg gateways: String) = links("192.0.2.3").apply {
            gateways.forEach { addRoute(route.newInstance(InetAddress.getByName(it))) }
        }
        callback.onLinkPropertiesChanged(first, via("192.0.2.1", "2001:db8::1"))
        callback.onLinkPropertiesChanged(first, via("2001:db8::1", "192.0.2.1"))
        callback.onLinkPropertiesChanged(first, via("192.0.2.2", "2001:db8::1"))
        callback.onLinkPropertiesChanged(first, via("192.0.2.2", "2001:db8::1").apply { interfaceName = "test1" })
        assertEquals(List(5) { Change.ROUTE to true }, changes)
    }

    @Test
    fun ignoresLateCallbacksAndTracksReconnect() {
        val callback = watcher()
        val next = ShadowNetwork.newInstance(101)
        callback.onAvailable(next)
        callback.onLost(first)
        callback.onCapabilitiesChanged(first, capabilities(vpn = true))
        callback.onLinkPropertiesChanged(first, links("192.0.2.3"))
        assertFalse(callback.vpnOnline)
        callback.onLost(next)
        callback.onAvailable(next)
        assertEquals(listOf(true, false, true).map { Change.DEFAULT_NETWORK to it }, changes)
    }
}
