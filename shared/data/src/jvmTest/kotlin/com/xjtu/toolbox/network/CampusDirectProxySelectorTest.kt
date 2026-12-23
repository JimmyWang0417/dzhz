package com.xjtu.toolbox.network

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CampusDirectProxySelectorTest {

    private val fakeProxy = Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved("127.0.0.1", 7897))

    private fun recordingDelegate(): Pair<ProxySelector, MutableList<URI?>> {
        val failed = mutableListOf<URI?>()
        val selector = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> = listOf(fakeProxy)
            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                failed.add(uri)
            }
        }
        return selector to failed
    }

    @Test
    fun `campus domains and known service IPs bypass system proxy`() {
        val (delegate, _) = recordingDelegate()
        val selector = CampusDirectProxySelector(delegate)

        val directUris = listOf(
            "https://xjtu.edu.cn/",
            "https://login.xjtu.edu.cn/cas/login",
            "https://jwxt.xjtu.edu.cn/jwapp/sys/emaphome/portal/index.do",
            "https://ywtb.xjtu.edu.cn/portal-api/v2/service/networkCheck",
            "https://webvpn.xjtu.edu.cn/",
            "http://rg.lib.xjtu.edu.cn:8086/",
            "https://JWXT.XJTU.EDU.CN./cas",
            "http://202.117.17.144:8071/",
            "socket://202.117.22.36:443",
            "socket://jwxt.xjtu.edu.cn:443",
        )
        directUris.forEach { raw ->
            assertEquals(listOf(Proxy.NO_PROXY), selector.select(URI.create(raw)), "expected DIRECT for $raw")
        }
    }

    @Test
    fun `external domains and lookalike hosts still use delegate proxy`() {
        val (delegate, failed) = recordingDelegate()
        val selector = CampusDirectProxySelector(delegate)

        val proxiedUris = listOf(
            "https://api.github.com/repos/xjtu-dzhz/dzhz/releases",
            "https://github.com/xjtu-dzhz/dzhz",
            "https://api.openai.com/v1/chat/completions",
            "https://api.dzhz.top/feedback",
            "https://evilxjtu.edu.cn/",
            "https://jwxt.xjtu.edu.cn.evil.com/",
            "http://202.117.evil.com/",
            "http://202.117.255.1/",
            "http://202.118.1.1/",
        )
        proxiedUris.forEach { raw ->
            assertEquals(listOf(fakeProxy), selector.select(URI.create(raw)), "expected delegate proxy for $raw")
        }

        val campusUri = URI.create("https://jwxt.xjtu.edu.cn/")
        val githubUri = URI.create("https://api.github.com/")
        selector.connectFailed(campusUri, fakeProxy.address(), IOException("boom"))
        selector.connectFailed(githubUri, fakeProxy.address(), IOException("boom"))
        assertEquals(listOf(githubUri), failed)
    }

    @Test
    fun `isCampusHost rejects malformed IPs and blanks`() {
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.0.0"))
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.255.255"))
        assertFalse(CampusDirectProxySelector.isCampusHost(null))
        assertFalse(CampusDirectProxySelector.isCampusHost(""))
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.256.1"))
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.01.1"))
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.1"))
        assertFalse(CampusDirectProxySelector.isCampusHost("202.117.1.1.1"))
        assertFalse(CampusDirectProxySelector.isCampusHost("evilxjtu.edu.cn"))
    }

    @Test
    fun `install is idempotent and respects proxyCampus opt-out`() {
        val original = ProxySelector.getDefault()
        val previous = System.getProperty(CampusDirectProxySelector.PROP_PROXY_CAMPUS)
        val (delegate, _) = recordingDelegate()
        try {
            ProxySelector.setDefault(delegate)
            System.setProperty(CampusDirectProxySelector.PROP_PROXY_CAMPUS, "true")
            CampusDirectProxySelector.install()
            assertSame(delegate, ProxySelector.getDefault())

            System.clearProperty(CampusDirectProxySelector.PROP_PROXY_CAMPUS)
            CampusDirectProxySelector.install()
            val installed = ProxySelector.getDefault()
            assertTrue(installed is CampusDirectProxySelector)
            CampusDirectProxySelector.install()
            assertSame(installed, ProxySelector.getDefault())
        } finally {
            if (previous == null) System.clearProperty(CampusDirectProxySelector.PROP_PROXY_CAMPUS)
            else System.setProperty(CampusDirectProxySelector.PROP_PROXY_CAMPUS, previous)
            ProxySelector.setDefault(original)
        }
    }
}
