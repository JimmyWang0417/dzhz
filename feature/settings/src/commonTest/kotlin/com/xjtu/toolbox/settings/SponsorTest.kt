package com.xjtu.toolbox.settings

import kotlin.test.Test
import kotlin.test.assertEquals

class SponsorTest {
    private fun reply(vararg skus: String) = """{"ec":200,"em":"","data":{"plan":{"plan_id":"p"},"list":[${skus.joinToString(",")}]}}"""

    @Test
    fun readsStockOfTheOneYuanItem() {
        val other = """{"sku_id":"a","name":"别的","price":"5.00","stock":3}"""
        assertEquals(SponsorStock.SoldOut, Sponsor.parse(reply(other, """{"sku_id":"b","name":"投喂","price":"1.00","stock":0}""")))
        assertEquals(SponsorStock.Available("b", 87), Sponsor.parse(reply("""{"sku_id":"b","price":"1.00","stock":"87"}""")))
        assertEquals(SponsorStock.Available("b", null), Sponsor.parse(reply("""{"sku_id":"b","price":"1.00","stock":""}""")))
        assertEquals(SponsorStock.Unknown, Sponsor.parse(reply(other)))
        assertEquals(SponsorStock.Unknown, Sponsor.parse("""{"ec":400,"em":"","data":[]}"""))
        assertEquals(SponsorStock.Unknown, Sponsor.parse("<html>"))
    }

    @Test
    fun amountNeverExceedsWhatIsLeft() {
        assertEquals(3, SponsorStock.Available("b", 3).most)
        assertEquals(Sponsor.MAX_YUAN, SponsorStock.Available("b", 87).most)
        assertEquals(Sponsor.MAX_YUAN, SponsorStock.Available("b", null).most)
    }

    @Test
    fun payUrlCarriesAmountAndEncodesName() {
        val base = "https://ifdian.net/order/create?product_type=1&plan_id=p&sku=%5B%7B%22sku_id%22%3A%22a%22%2C%22count%22%3A7%7D%5D&custom_order_id=dzhz_6.7.0_android"
        assertEquals(base, Sponsor.payUrl("a", 7, "  ", "6.7.0_android", plan = "p"))
        assertEquals("$base&remark=%E7%A7%B0%E5%91%BC%EF%BC%9AA%26B%20c", Sponsor.payUrl("a", 7, " A&B c ", "6.7.0_android", plan = "p"))
    }
}
