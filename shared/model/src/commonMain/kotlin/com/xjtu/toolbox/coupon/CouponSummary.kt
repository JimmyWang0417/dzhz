package com.xjtu.toolbox.coupon

import kotlinx.serialization.Serializable

@Serializable
data class CouponSummary(val value: String, val detail: String?, val count: Int?) {
    fun preserveBadge(previous: Int?) = copy(count = count ?: previous)

    companion object {
        /** A complete badge requires both counts. The page can show a partial summary first. */
        fun fromPageCounts(pending: Int?, usable: Int?): CouponSummary {
            val parts = buildList {
                if (pending != null && pending > 0) add("$pending 个待领取")
                if (usable != null && usable > 0) add("$usable 个待使用")
            }
            val count = if (pending != null && usable != null) pending + usable else null
            return CouponSummary(parts.firstOrNull() ?: "暂无可用", parts.getOrNull(1), count)
        }
    }
}
