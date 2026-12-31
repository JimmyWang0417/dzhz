package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CouponExpiryTest {
    private fun coupon(end: String) = CouponRecord(
        sendId = end, showCardId = end, voucherName = "校庆加餐券", typeName = "加餐券",
        amountFen = 500, leftAmountFen = 500, leftCount = 1, startDate = "2026-04-04", endDate = end, imageUrl = "",
    )

    private fun at(month: Int, day: Int, hour: Int, minute: Int) = campusEpochMsOf(LocalDateTime(2026, month, day, hour, minute))

    @Test
    fun `有效期算到最后那天结束，不落到第二天`() {
        assertEquals(at(4, 14, 23, 59), coupon("2026-04-14").expiresAt)
        assertEquals(at(4, 14, 23, 59), coupon("2026-04-14 23:59").expiresAt)
        assertEquals(at(4, 14, 18, 0), coupon("2026-04-14 18:00:00").expiresAt)
    }

    @Test
    fun `认不出的有效期不猜`() {
        assertNull(coupon("").expiresAt)
        assertNull(coupon("长期有效").expiresAt)
        assertNull(listOf(coupon(""), coupon("长期有效")).earliestExpiry(0L))
    }

    @Test
    fun `几张券取还没过期里最早的`() {
        val coupons = listOf(coupon("2026-04-20"), coupon("2026-04-10"), coupon(""), coupon("2026-04-14"))
        assertEquals(at(4, 14, 23, 59), coupons.earliestExpiry(at(4, 11, 0, 0)))
    }

    @Test
    fun `到期时间不同的券分开计数`() {
        val coupons = listOf(coupon("2026-04-20"), coupon(""), coupon("2026-04-14"), coupon("2026-04-14 23:59"))
        assertEquals(listOf(at(4, 14, 23, 59) to 2, at(4, 20, 23, 59) to 1, 0L to 1), coupons.countByExpiry(at(4, 11, 0, 0)))
    }
}
