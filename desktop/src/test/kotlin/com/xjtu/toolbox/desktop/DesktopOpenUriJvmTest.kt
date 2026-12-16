package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.nav.AppRoute
import java.net.URI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** macOS 的 `xjtu://` 激活：回调里的链接按白名单解析，只在 macOS 上装。AWT 那一层用假注册器代替。 */
class DesktopOpenUriJvmTest {

    @Test
    fun `白名单内的链接解成路由，其余丢掉`() {
        assertEquals(AppRoute.Schedule, DesktopOpenUri.route(URI("xjtu://schedule")))
        assertNull(DesktopOpenUri.route(URI("xjtu://no-such-page")))
        assertNull(DesktopOpenUri.route(URI("https://example.com/schedule")))
        assertNull(DesktopOpenUri.route(URI("file:///etc/passwd")))
    }

    @Test
    fun `macOS 上装回调，收到的链接交给 onOpen`() {
        val opened = mutableListOf<AppRoute>()
        var handler: ((URI) -> Unit)? = null
        assertTrue(DesktopOpenUri.install({ opened += it }, mac = true, register = { handler = it; true }))

        handler!!(URI("xjtu://schedule"))
        handler!!(URI("xjtu://bogus"))
        handler!!(URI("http://evil.example/"))
        assertEquals(listOf<AppRoute>(AppRoute.Schedule), opened)
    }

    @Test
    fun `非 macOS 不碰 AWT`() {
        var touched = false
        assertFalse(DesktopOpenUri.install({}, mac = false, register = { touched = true; true }))
        assertFalse(touched)
    }

    @Test
    fun `AWT 不支持时返回 false`() {
        assertFalse(DesktopOpenUri.install({}, mac = true, register = { false }))
    }
}
