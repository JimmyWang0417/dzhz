package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.CancellationException

/** OkHttp binding for the shared coupon protocol. */
class CouponApi(private val site: SiteSession) {
    private val epoch = AccountContext.switchEpoch
    private val api = CouponApiCore(
        read = { exchange(it, read = true) },
        write = { exchange(it, read = false) },
    )

    suspend fun queryCoupons(filter: CouponFilter, page: Int = 1, pageSize: Int = 20): CouponPage =
        api.queryCoupons(filter, page, pageSize)

    suspend fun getCouponDetail(showCardId: String): CouponDetail = api.getCouponDetail(showCardId)

    suspend fun activateCoupon(showCardId: String) = api.activateCoupon(showCardId)

    private suspend fun exchange(request: CasRequest, read: Boolean): String = try {
        site.executeWithReAuth(
            request.toOkHttpRequest(oneShot = !read),
            followRedirects = read,
            accountEpoch = epoch,
            replayOnAuthFailure = read,
        ).use { response ->
            if (!response.isSuccessful) {
                if (!read && response.code in 300..399) {
                    val location = response.header("Location")?.let(response.request.url::resolve)
                    if (location != null && XJTULogin.isCasLoginUrl(location)) throw AuthExpiredException("加餐券")
                }
                error("加餐券接口请求失败: HTTP ${response.code}")
            }
            response.body.string().also {
                if (!read && CouponProtocol.isActivationAuthFailure(it)) throw AuthExpiredException("加餐券")
            }
        }
    } catch (_: AccountSwitchedException) {
        throw CancellationException("加餐券账号已失效")
    } finally {
        if (AccountContext.switchEpoch != epoch) throw CancellationException("加餐券账号已失效")
    }
}
