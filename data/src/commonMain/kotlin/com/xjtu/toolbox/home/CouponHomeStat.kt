package com.xjtu.toolbox.home

import com.xjtu.toolbox.card.CouponEntryStat
import com.xjtu.toolbox.nav.AppRoute

/** 校园卡页那条加餐券入口的两行状态，和首页那格是同一份。 */
fun HomeStatStore.couponEntry(): CouponEntryStat? =
    pushed(AppRoute.Coupon)?.let { CouponEntryStat(it.value, it.detail, it.count ?: 0) }

/** 券页查到了最新的。[count] 为 null 是只查了一类，张数不全，沿用上次算全的那个。 */
fun HomeStatStore.publishCoupons(value: String, detail: String?, count: Int?) {
    push(AppRoute.Coupon, HomeStat(value, detail, count = count ?: pushed(AppRoute.Coupon)?.count))
}
