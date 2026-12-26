package com.xjtu.toolbox.ios

import com.xjtu.toolbox.browser.BrowserDocument
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class IosBrowserActionsTest {
    private val site = "https://fixture.xjtu.edu.cn/contacts"

    @Test
    fun actionsReadHistoryEvenWhenWebKitDidNotNotify() {
        val document = BrowserDocument(site)
        val next = "$site?id=2"
        assertEquals(next, document.actionPage(next, committed = true))
        assertEquals(next, document.actionLocation)
        assertEquals(site, document.url)
        assertNull(document.actionPage(null, committed = true))
        assertNull(document.actionPage("https://other.example/", committed = true))
        assertNull(document.actionPage(site, committed = false))
        assertEquals(next, document.actionLocation)
    }

    @Test
    fun gestureNeedsMainFrameTapAndTwoPublicAddresses() {
        val document = BrowserDocument(site)
        fun gesture(current: String, tapped: Boolean = true, mainFrame: Boolean = true) =
            document.gesturePage(document.actionPage(current, committed = true), tapped, mainFrame)

        val privatePage = "$site?ticket=fixture"
        val next = "$site#/phone"
        assertNull(gesture(privatePage))
        assertEquals(next, gesture(next))
        assertNull(gesture(next, tapped = false))
        assertNull(gesture(next, mainFrame = false))
        document.navigate(privatePage)
        assertNull(gesture(next))
    }
}
