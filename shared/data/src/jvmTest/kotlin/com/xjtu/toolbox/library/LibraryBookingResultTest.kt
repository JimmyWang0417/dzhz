package com.xjtu.toolbox.library

import com.xjtu.toolbox.auth.SessionExpiredException
import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 预约只发一次、不跟跳转，结果要从跳转去向和复核里认出来。 */
class LibraryBookingResultTest {
    private val base = LibraryPages.BASE_URL
    private val noBooking = "<html><body><p>${"占位".repeat(30)}</p>您暂无座位预约</body></html>"
    private val changes = mutableListOf<String>()

    private fun service(location: String, read: (path: String, booked: Boolean) -> String) = LibraryService(
        { call ->
            if (call.mode == LibraryRequest.Mode.CHANGE) {
                changes += call.url
                LibraryResponse(call.url, 302, "") { if (it == "Location") location else null }
            } else {
                LibraryResponse(call.url, 200, read(call.url.removePrefix(base), changes.isNotEmpty()))
            }
        },
        { _, _, _ -> },
    ) { SessionExpiredException("图书馆") }

    @Test
    fun `跳到我的预约但复核失败时算已提交`() = runTest {
        val result = service("$base/my/") { _, booked -> if (booked) throw IOException("timeout") else noBooking }.bookSeat("A01", "north2east")
        assertTrue(result.success)
        assertFalse(result.verified)
        assertEquals(1, changes.size)
    }

    @Test
    fun `跳回座位页时读出学校写的原因`() = runTest {
        val result = service("$base/seat/") { path, _ ->
            if (path == "/seat/") "<html><body><div class=\"alert\">30分钟内不能重复预约</div>${"占位".repeat(30)}</body></html>" else noBooking
        }.bookSeat("A01", "north2east")
        assertFalse(result.success)
        assertContains(result.message, "30分钟内不能重复预约")
        assertEquals(1, changes.size)
    }

    @Test
    fun `跳去登录页时说登录失效`() = runTest {
        val result = service("https://login.xjtu.edu.cn/cas/login?service=x") { _, _ -> noBooking }.bookSeat("A01", "north2east")
        assertFalse(result.success)
        assertContains(result.message, "登录")
        assertEquals(1, changes.size)
    }

    @Test
    fun `只写了暂无的页面算没有预约，网关改写过的按钮地址还原成原站`() {
        assertEquals(LibraryPages.MyPage.NoBooking, LibraryPages.parseMyPage(noBooking, "$base/my/"))
        val gateway = com.xjtu.toolbox.webvpn.WebVpnUtil.getVpnUrl("$base/my/?cancel=1&ri=88").substringAfter("webvpn.xjtu.edu.cn")
        val html = "<html><body><p>${"占位".repeat(30)}</p>二楼 A123 预约状态：已预约 <a href=\"${gateway.replace("&", "&amp;")}\">取消预约</a></body></html>"
        val booked = LibraryPages.parseMyPage(html, "$base/my/") as LibraryPages.MyPage.Booked
        assertEquals("$base/my/?cancel=1&ri=88", booked.info.actionUrls["取消预约"])
    }
}
