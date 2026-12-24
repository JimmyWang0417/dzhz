package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.network.CampusDirectProxySelector
import java.net.ProxySelector
import kotlin.test.Test
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CampusProxyStartupTest {
    @Test
    fun installsCampusSelectorBeforeLaunch() {
        val original = ProxySelector.getDefault()
        val key = CampusDirectProxySelector.PROP_PROXY_CAMPUS
        val previous = System.clearProperty(key)
        try {
            ProxySelector.setDefault(null)
            var launched = false
            runDesktop(emptyArray()) { _, _ ->
                assertIs<CampusDirectProxySelector>(ProxySelector.getDefault())
                launched = true
            }
            assertTrue(launched)
        } finally {
            ProxySelector.setDefault(original)
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
        }
    }
}
