package com.xjtu.toolbox.plugin

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.net.InetAddress
import java.net.UnknownHostException
import okhttp3.Dns

/** Validate the addresses OkHttp itself uses. The catalog and subscription code validate each redirect. */
fun desktopPluginHttpEngine(): HttpClientEngine = OkHttp.create {
    config {
        followRedirects(false)
        followSslRedirects(false)
        dns(DesktopPluginDns())
    }
}

internal class DesktopPluginDns(private val resolver: Dns = Dns.SYSTEM) : Dns {
    override fun lookup(hostname: String): List<InetAddress> {
        val addresses = resolver.lookup(hostname)
        if (addresses.isEmpty() || addresses.any { !PluginRepoUrlParser.isPublicAddress(it.address) }) {
            throw UnknownHostException(hostname)
        }
        return addresses
    }
}
