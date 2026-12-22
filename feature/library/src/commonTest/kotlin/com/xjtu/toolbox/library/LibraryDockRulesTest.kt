package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals

/** 底部操作栏规则：没选其他空座时平铺主动作与取消动作；选中其他空座时切到预约 / 换座并隐藏取消按钮。 */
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
    fun `待签到 没选座平铺签到与取消 选了别的座是换座`() {
        val b = booking("签到", "取消预约")
        assertEquals(DockAction.BookingActions("签到" to "/act/签到", "取消预约" to "/act/取消预约"), action(null, b))
        assertEquals(DockAction.Swap("A07"), action("A07", b))
    }

    @Test
    fun `使用中平铺中途离开与退座`() {
        val b = booking("中途离开", "退座")
        assertEquals(DockAction.BookingActions("中途离开" to "/act/中途离开", "退座" to "/act/退座"), action(null, b))
        assertEquals(DockAction.Swap("A07"), action("A07", b))
    }

    @Test
    fun `暂离平铺中途返回与退座`() {
        assertEquals(
            DockAction.BookingActions("中途返回" to "/act/中途返回", "退座" to "/act/退座"),
            action(null, booking("中途返回", "退座")),
        )
    }

    @Test
    fun `预约在别的校区 没选座照常平铺 选了这边的座说明不能直接换`() {
        val b = booking("签到", "取消预约")
        assertEquals(DockAction.BookingActions("签到" to "/act/签到", "取消预约" to "/act/取消预约"), action(null, b, foreign = true))
        assertEquals(DockAction.Foreign("A07", "北楼二层外文库（东）"), action("A07", b, foreign = true))
    }

    @Test
    fun `已过期的预约当作没有`() {
        val b = booking("签到", "取消预约")
        assertEquals(DockAction.Book("A07"), action("A07", b, active = false))
        assertEquals(DockAction.Hint("点地图上的空座选座"), action(null, b, active = false))
        assertEquals(null, LibraryDockRules.bookingActions(b, expired = true, canBook = true))
    }

    @Test
    fun `本端只读 什么按钮都不给`() {
        assertEquals(DockAction.None, action("A07", null, canBook = false))
        assertEquals(DockAction.None, action(null, booking("签到", "取消预约"), canBook = false))
    }

    @Test
    fun `换座不进入平铺按钮也不当主动作`() {
        assertEquals(
            DockAction.BookingActions("签到" to "/act/签到", "取消预约" to "/act/取消预约"),
            LibraryDockRules.bookingActions(booking("换座", "签到", "取消预约"), expired = false, canBook = true),
        )
    }

    @Test
    fun `只有取消动作时只显示取消按钮`() {
        assertEquals(
            DockAction.BookingActions(null, "取消预约" to "/act/取消预约"),
            LibraryDockRules.bookingActions(booking("取消预约"), expired = false, canBook = true),
        )
    }

    @Test
    fun `中途离开与中途返回共存时优先主推中途返回并保留中途离开`() {
        val b = booking("中途离开", "中途返回", "退座")
        assertEquals(
            DockAction.BookingActions(
                primary = "中途返回" to "/act/中途返回",
                cancel = "退座" to "/act/退座",
                extra = listOf("中途离开" to "/act/中途离开"),
            ),
            LibraryDockRules.bookingActions(b, expired = false, canBook = true),
        )
    }
}
