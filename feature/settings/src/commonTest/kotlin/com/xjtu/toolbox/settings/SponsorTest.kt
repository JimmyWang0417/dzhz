package com.xjtu.toolbox.settings

import io.ktor.http.decodeURLQueryComponent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SponsorTest {
    private val sku = "cad3228e01e811f2aa1b52540083324c"
    private val now = 1_798_900_000_000L
    private val hour = 3600_000L
    private val feed = SponsorItem(sku, null)

    private fun itemBody(stock: Int?) =
        """{"planId":"cad018c801e811f2ac1652540083324c","sku":"$sku","stock":$stock}"""

    private fun board(cents: Int, updatedAt: Long? = now - hour, month: String = "2027-01") =
        Sponsor.parseBoard("""{"month":"$month","monthCents":$cents,"capCents":10000,"updatedAt":$updatedAt,"thanks":[]}""")

    private fun judge(board: SponsorBoard?, item: SponsorItem? = feed, knownFull: Boolean = false) =
        Sponsor.judge(board, now, item, knownFull)

    @Test
    fun parsesBoardAndItem() {
        assertEquals(SponsorBoard(10000, 2500, "2027-01", now - hour), board(2500))
        assertNull(Sponsor.parseBoard("<html>"))
        assertNull(Sponsor.parseBoard("""{"monthCents":0,"capCents":0}"""))
        assertNull(Sponsor.parseBoard("""{"error":"看板暂未开放"}"""))
        assertEquals(SponsorItem(sku, 84), Sponsor.parseItem(itemBody(84)))
        assertEquals(SponsorItem(sku, null), Sponsor.parseItem(itemBody(null)))
        assertNull(Sponsor.parseItem(itemBody(-1)))
        assertNull(Sponsor.parseItem("{}"))
    }

    @Test
    fun parsesAfdianReplyInEveryStockForm() {
        fun reply(vararg skus: String) = Sponsor.parseAfdian("""{"ec":200,"em":"","data":{"list":[${skus.joinToString(",")}]}}""")
        val other = """{"sku_id":"${"a".repeat(32)}","price":"5.00","stock":3}"""
        assertEquals(SponsorItem(sku, 87), reply(other, """{"sku_id":"$sku","price":"1.00","stock":"87"}"""))
        assertEquals(SponsorItem(sku, 0), reply("""{"sku_id":"$sku","price":"1.00","stock":0}"""))
        assertEquals(SponsorItem(sku, null), reply("""{"sku_id":"$sku","price":"1.00","stock":""}"""))
        assertEquals(SponsorItem(sku, null), reply("""{"sku_id":"$sku","price":"1.00","stock":null}"""))
        assertNull(reply(other))
        assertNull(reply("""{"sku_id":"bad id","price":"1.00"}"""))
        assertNull(Sponsor.parseAfdian("""{"ec":400,"em":"","data":[]}"""))
    }

    @Test
    fun freshBoardShowsExactLeftAndStopsRetrying() {
        assertEquals(SponsorReading(SponsorStock.Available(sku, 75, null, exact = true), settled = true), judge(board(2500)))
        assertEquals(SponsorReading(SponsorStock.Full, settled = true), judge(board(10000)))
        assertEquals(SponsorReading(SponsorStock.Full, settled = true), judge(board(10500), item = null))
        // 官网说没满，早先记下的已满就不算数（比如有退款）
        assertIs<SponsorStock.Available>(judge(board(2500), knownFull = true).stock)
    }

    @Test
    fun missingBoardStillLetsPeopleGive() {
        val reading = judge(board = null)
        val stock = assertIs<SponsorStock.Available>(reading.stock)
        assertFalse(stock.exact)
        assertFalse(reading.settled)
        assertEquals(Sponsor.MAX_YUAN, stock.most)
        assertEquals(SponsorReading(SponsorStock.Full, settled = false), judge(board = null, knownFull = true))
        assertEquals(SponsorReading(SponsorStock.Unknown, settled = false), judge(board = null, item = null))
    }

    @Test
    fun staleBoardHidesNumberButKeepsLimits() {
        val stale = assertIs<SponsorStock.Available>(judge(board(9700, updatedAt = now - 4 * hour)).stock)
        assertFalse(stale.exact)
        assertEquals(3, stale.most)
        assertFalse(assertIs<SponsorStock.Available>(judge(board(0, updatedAt = null)).stock).exact)
        assertEquals(SponsorStock.Full, judge(board(10000, updatedAt = now - 48 * hour)).stock)
        assertTrue(assertIs<SponsorStock.Available>(judge(board(0, updatedAt = now - 3 * hour)).stock).exact)
    }

    @Test
    fun amountRespectsEveryLimit() {
        fun most(cents: Int, stock: Int?) = assertIs<SponsorStock.Available>(judge(board(cents), SponsorItem(sku, stock)).stock).most
        assertEquals(10, most(0, null))
        assertEquals(3, most(9650, 84))
        assertEquals(2, most(0, 2))
        assertEquals(0, most(0, 0))
    }

    @Test
    fun retryNeverTakesAwayAWorkingForm() {
        val form = SponsorStock.Available(sku, null, null, exact = false)
        assertEquals(form, Sponsor.merge(form, SponsorStock.Unknown))
        assertEquals(SponsorStock.Full, Sponsor.merge(form, SponsorStock.Full))
        assertEquals(form, Sponsor.merge(SponsorStock.Unknown, form))
        assertEquals(SponsorStock.Unknown, Sponsor.merge(SponsorStock.Loading, SponsorStock.Unknown))
        assertEquals(listOf(3L, 6L, 12L, 24L, 48L, 60L, 60L), (0..6).map { Sponsor.retryDelay(it) / 1000 })
        assertEquals(60_000L, Sponsor.retryDelay(1000))
    }

    @Test
    fun remarkKeepsNameSeparateFromOptionalMessage() {
        assertEquals("称呼：小明", Sponsor.remark(" 小明 ", " "))
        assertEquals("加油", Sponsor.remark("", " 加油 "))
        assertEquals("称呼：\n称呼：保留原文", Sponsor.remark("", "称呼：保留原文"))
        assertEquals("称呼：小明\n加油", Sponsor.remark("小明\n其他", "加油"))
        assertEquals(500, Sponsor.remark("", "a".repeat(501)).length)
    }

    @Test
    fun checkoutEncodesOneRemarkWithoutChangingAmountOrSource() {
        val base = Sponsor.payUrl(sku, 7, " ", "6.7.0_android")
        assertFalse(base.contains("remark="))
        assertTrue(base.endsWith("&custom_order_id=dzhz_6.7.0_android"))
        assertTrue(base.decodeURLQueryComponent().contains(""""count":7"""))
        val url = Sponsor.payUrl(sku, 7, " A&B ", "6.7.0_android", "加油 + 1\n#&?")
        assertTrue(url.startsWith("$base&remark="))
        val encoded = url.substringAfter("&remark=")
        assertFalse(encoded.contains('&'))
        assertEquals("称呼：A&B\n加油 + 1\n#&?", encoded.decodeURLQueryComponent())
    }
}
