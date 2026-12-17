package com.xjtu.toolbox.account

import com.xjtu.toolbox.coupon.CouponApiCore
import com.xjtu.toolbox.coupon.CouponSource
import kotlinx.coroutines.CancellationException

/** Bind the original coupon reads to the current CAS account and its lifetime. */
internal fun KtorAccounts.coupons(epoch: Long, interactive: Boolean): CouponSource = CouponApiCore(
    read = { request -> withAccount(epoch) { it.readCoupon(request, interactive) } },
    image = { url ->
        try {
            withAccount(epoch) { it.readCouponImage(url) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    },
)
