package com.xjtu.toolbox.browser

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserBackTest {
    @Test
    fun positionsRequireTheSameVisitAndOwnerAndNeverRestoreTickets() {
        val positions = BrowserReturnPositions()
        val visit = listOf("page")
        val owner = listOf("plugin")
        val url = "https://example.org/article/2"
        positions.save(visit, owner, url)
        assertNull(positions.take(listOf("page"), owner))
        assertEquals(url, positions.take(visit, owner))
        assertNull(positions.take(visit, owner))
        positions.save(visit, owner, url)
        assertNull(positions.take(visit, listOf("plugin")))
        positions.save(visit, owner, url)
        positions.retain(emptyList())
        assertNull(positions.take(visit, owner))
        positions.save(visit, owner, "$url?ticket=test")
        assertNull(positions.take(visit, owner))
    }

    @Test
    fun skipsAuthenticationButKeepsOrdinaryApplicationEntries() {
        listOf(
            "https://webvpn.xjtu.edu.cn/login",
            "https://dzpz.xjtu.edu.cn/wui/cas-entrance.jsp?path=%2Fworkflow",
            "https://egc.xjtu.edu.cn/page/cas/receiveCas.html?version=1",
            "https://gyyd.xjtu.edu.cn/h5/index.html?code=test&state=1234",
            "https://reservation.xjtu.edu.cn/h5/?ticket=synthetic",
            "https://CAS.xjtu.edu.cn/",
        ).forEach { assertTrue(isBrowserAuthHop(it), it) }
        listOf(
            "https://workflow.xjtu.edu.cn/fe/taskCenter/one/application?app_id=278",
            "https://lms-h5.xjtu.edu.cn/home",
            "https://example.com/castle/blog?code=promo",
            "https://example.com/article?next=https://login.xjtu.edu.cn/cas/login",
        ).forEach { assertFalse(isBrowserAuthHop(it), it) }
    }

    @Test
    fun browserKeepsAuthenticationAndCaptchasOutOfDarkModeAndExternalActions() {
        assertTrue(BrowserPreferences.shouldSkip("https://IDENTITY1.xjtu.edu.cn/authorize"))
        assertTrue(BrowserPreferences.shouldSkip("https://example.org/image?name=GeeTest"))
        assertFalse(BrowserPreferences.shouldSkip("https://example.org/reading"))
        assertNull(browserPublicActionUrl("https://example.org/resource?Token=synthetic"))
        assertNull(browserPublicActionUrl("https://guest:synthetic@example.org/reading"))
        assertNull(browserPublicActionUrl("https://login.xjtu.edu.cn/cas/login"))
        assertNull(browserPublicActionUrl("https://identity1.xjtu.edu.cn/authorize"))
        assertNull(browserPublicActionUrl("https://example.org/#access_token=synthetic"))
        assertNull(browserPublicActionUrl("https://example.org/#/callback?state=synthetic"))
        assertEquals("https://example.org/reading#part", browserPublicActionUrl("https://example.org/reading#part"))
        assertEquals("https://example.org/reading?id=9", browserPublicActionUrl("https://example.org/reading?id=9"))
    }

    @Test
    fun browserBackPrefersUsablePageAndClosesAtHistoryStart() {
        val history = listOf(
            "https://lms-h5.xjtu.edu.cn/home",
            "https://login.xjtu.edu.cn/cas/login",
            "https://lms-h5.xjtu.edu.cn/callback?ticket=synthetic",
            "https://lms-h5.xjtu.edu.cn/course/1",
            "https://lms-h5.xjtu.edu.cn/course/2",
        )
        assertEquals(3, browserBackSteps(3, 1, history::getOrNull))
        assertEquals(1, browserBackSteps(4, 1, history::getOrNull))
        assertEquals(2, browserBackSteps(3, 2, history::getOrNull))
        assertNull(browserBackSteps(0, 1, history::getOrNull))
        assertNull(browserBackSteps(3, 4, history::getOrNull))
        assertNull(browserBackSteps(2, 1) { history.getOrNull(it + 1) })
    }
}
