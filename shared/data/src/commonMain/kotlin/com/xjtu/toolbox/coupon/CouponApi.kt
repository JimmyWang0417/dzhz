package com.xjtu.toolbox.coupon

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.toOkHttpRequest

/** OkHttp binding for the shared coupon protocol. */
class CouponApi(private val site: SiteSession) {
    private val api = CouponApiCore(read = ::exchange, write = ::exchange)

    suspend fun queryCoupons(filter: CouponFilter, page: Int = 1, pageSize: Int = 20): CouponPage =
        api.queryCoupons(filter, page, pageSize)

    suspend fun getCouponDetail(showCardId: String): CouponDetail = api.getCouponDetail(showCardId)

    suspend fun activateCoupon(showCardId: String) = api.activateCoupon(showCardId)

    private suspend fun exchange(request: CasRequest): String =
        site.executeWithReAuth(request.toOkHttpRequest()).use { response ->
            if (!response.isSuccessful) error("加餐券接口请求失败: HTTP ${response.code}")
            response.body.string()
        }
}
