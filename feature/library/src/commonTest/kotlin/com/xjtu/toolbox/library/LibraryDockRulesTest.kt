package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals

/** 底部主按钮的规则：没点别的座位时做「我的预约」的正事，点了别的座位就是换座 / 预约。 */
class LibraryDockRulesTest {

    private fun booking(vararg actions: String) =
        MyBookingInfo(seatId = "A01", area = "北楼二层外文库（东）", statusText = "已预约", actionUrls = actions.associateWith { "/act/$it" })

    private fun action(selected: String?, booking: MyBookingInfo?, active: Boolean = booking != null, foreign: Boolean = false, canBook: Boolean = true) =
        LibraryDockRules.action(selected, booking, active, foreign, canBook, planMode = true)

    @Test
    fun `没有预约 没选座给提示 选了就预约`() {
        assertEquals(DockAction.Hint("点地图上的空座选座"), action(null, null))
        assertEquals(DockAction.Book("A07"), action("A07", null))
    }

    @Test
    fun `待签到 没选座是签到 选了别的座是换座`() {
        val b = booking("签到", "取消预约")
        assertEquals(DockAction.BookingStep("签到", "/act/签到"), action(null, b))
        assertEquals(DockAction.Swap("A07"), action("A07", b))
    }

    @Test
    fun `使用中只有离开类操作 主按钮不放`() {
        val b = booking("中途离开", "退座")
        assertEquals(DockAction.None, action(null, b))
        assertEquals(LibraryDockRules.bookingSteps(b, expired = false, canBook = true), null to listOf("中途离开" to "/act/中途离开", "退座" to "/act/退座"))
        assertEquals(DockAction.Swap("A07"), action("A07", b))
    }

    @Test
    fun `暂离 没选座是中途返回`() {
        assertEquals(DockAction.BookingStep("中途返回", "/act/中途返回"), action(null, booking("中途返回", "退座")))
    }

    @Test
    fun `预约在别的校区 没选座照常 选了这边的座说明不能直接换`() {
        val b = booking("签到", "取消预约")
        assertEquals(DockAction.BookingStep("签到", "/act/签到"), action(null, b, foreign = true))
        assertEquals(DockAction.Foreign("A07", "北楼二层外文库（东）"), action("A07", b, foreign = true))
    }

    @Test
    fun `已过期的预约当作没有`() {
        val b = booking("签到")
        assertEquals(DockAction.Book("A07"), action("A07", b, active = false))
        assertEquals(DockAction.Hint("点地图上的空座选座"), action(null, b, active = false))
        assertEquals(null to emptyList<Pair<String, String>>(), LibraryDockRules.bookingSteps(b, expired = true, canBook = true))
    }

    @Test
    fun `本端只读 什么按钮都不给`() {
        assertEquals(DockAction.None, action("A07", null, canBook = false))
        assertEquals(DockAction.None, action(null, booking("签到"), canBook = false))
    }

    @Test
    fun `换座不进离开类菜单 也不当正事`() {
        val (main, rest) = LibraryDockRules.bookingSteps(booking("换座", "签到", "取消预约"), expired = false, canBook = true)
        assertEquals("签到" to "/act/签到", main)
        assertEquals(listOf("取消预约" to "/act/取消预约"), rest)
    }
}
