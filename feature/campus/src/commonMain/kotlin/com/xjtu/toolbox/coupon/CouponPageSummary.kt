package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.card.CouponEntryStat

/** The coupon page and campus-card entrance use the same summary and badge rule. */
class CouponPageSummary(
    private val read: () -> CouponSummary?,
    private val write: (CouponSummary) -> Unit,
) {
    fun entry(): CouponEntryStat? = read()?.let { CouponEntryStat(it.value, it.detail, it.count ?: 0) }

    fun publish(value: String, detail: String?, count: Int?) {
        val previous = if (count == null) read()?.count else null
        write(CouponSummary(value, detail, count).preserveBadge(previous))
    }
}
