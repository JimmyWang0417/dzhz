package com.xjtu.toolbox.main

import android.net.ConnectivityManager
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import java.net.InetAddress

/** 默认网络回调按顺序在主线程投递。只消费系统送来的快照，回调内同步查询可能拿到上一张网。 */
internal class DefaultNetworkCallback(
    private var current: Network?,
    capabilities: NetworkCapabilities?,
    properties: LinkProperties?,
    private val changed: (Change, Boolean) -> Unit,
) : ConnectivityManager.NetworkCallback() {
    enum class Change { DEFAULT_NETWORK, ROUTE, STATUS }

    private class Capabilities(caps: NetworkCapabilities?) {
        val vpn = caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
        val wifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val cellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val validated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
        val internet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    // 路由与 DNS 可能在同一个 Network 内改变。保留集合快照，忽略系统枚举顺序，不记录地址。
    private data class Path(
        val name: String?,
        val addresses: Set<LinkAddress>,
        val routes: Set<RouteInfo>,
        val dns: Set<InetAddress>,
    )

    private fun fingerprint(link: LinkProperties?) = link?.let {
        Path(it.interfaceName, it.linkAddresses.toSet(), it.routes.toSet(), it.dnsServers.toSet())
    }

    private var caps = Capabilities(capabilities)
    private var path = fingerprint(properties)
    private val online get() = caps.internet ?: (current != null)
    val vpnOnline get() = caps.vpn && online

    override fun onAvailable(network: Network) {
        if (current == network) return
        changeDefault(network)
    }

    override fun onLost(network: Network) {
        if (current == network) changeDefault(null)
    }

    private fun changeDefault(network: Network?) {
        current = network
        caps = Capabilities(null)
        path = null
        changed(Change.DEFAULT_NETWORK, online)
    }

    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
        if (network != current) return
        val old = caps
        caps = Capabilities(networkCapabilities)
        if (old.vpn != caps.vpn || old.wifi != caps.wifi || old.cellular != caps.cellular) {
            changed(Change.ROUTE, online)
        } else if (old.validated != caps.validated || old.internet != caps.internet) {
            changed(Change.STATUS, online)
        }
    }

    override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
        if (network != current) return
        val next = fingerprint(linkProperties)
        if (path == next) return
        path = next
        changed(Change.ROUTE, online)
    }
}
