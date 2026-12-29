// l10n-ignore-file
package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.activateCoupon
import com.xjtu.toolbox.auth.readCoupon
import com.xjtu.toolbox.auth.readCouponImage

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.coupon.CouponApiCore
import com.xjtu.toolbox.coupon.CouponSource
import kotlinx.coroutines.CancellationException

/** 将餐券操作绑定到已提交账号；后台调用方仅允许只读。 */
internal fun KtorAccounts.coupons(epoch: Long, interactive: Boolean): CouponSource {
    suspend fun <T> withCouponAccount(call: suspend (CampusSession) -> T): T {
        try {
            return withAccount(epoch) { session ->
                if (committedEpoch.value != epoch) throw CancellationException("加餐券账号已失效")
                try {
                    call(session)
                } finally {
                    if (committedEpoch.value != epoch) throw CancellationException("加餐券账号已失效")
                }
            }
        } catch (_: AccountSwitchedException) {
            throw CancellationException("加餐券账号已失效")
        }
    }

    return CouponApiCore(
        read = { request -> withCouponAccount { it.readCoupon(request, interactive) } },
        write = if (interactive) {
            { request -> withCouponAccount { it.activateCoupon(request) } }
        } else null,
        image = { url ->
            try {
                withCouponAccount { it.readCouponImage(url) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
        },
    )
}
