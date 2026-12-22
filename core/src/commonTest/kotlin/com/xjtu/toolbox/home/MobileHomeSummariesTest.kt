package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import kotlin.test.*

class MobileHomeSummariesTest {
    private var now = 10_000L
    private fun cache(name: String) = KeyValueScheduleCacheStore(keyValueStore("test_home_summary_$name")) { now }

    @Test fun pageCardAndHomeReadTheSameBadgeForOneAccountOnly() {
        val a = cache("a")
        val b = cache("b")
        val coupons = MobileHomeSummaries.coupons(a)
        val id = AppRoute.Coupon.id
        a.dropJson("home_stat_$id")
        b.dropJson("home_stat_$id")
        val before = a.revision.value
        coupons.publish("2 个待领取", "1 个待使用", 3)
        assertTrue(a.revision.value > before)
        assertEquals(3, coupons.entry()?.badge)
        coupons.publish("1 个待使用", null, null)
        assertEquals(HomeStat("1 个待使用", count = 3), MobileHomeSummaries.collect(a)[id])
        assertNull(MobileHomeSummaries.collect(b)[id])
        MobileHomeSummaries.coupons(b).publish("暂无可用", null, 0)
        MobileHomeSummaries.push(a, AppRoute.Coupon, null)
        assertNull(coupons.entry())
        assertEquals(0, MobileHomeSummaries.collect(b)[id]?.count)
    }

    @Test fun originalCacheKeysAndExpiryRemainReadable() {
        val cache = cache("expiry")
        cache.writeJson("home_stat_coupon", """{"value":"旧摘要","count":2}""")
        MobileHomeSummaries.push(cache, AppRoute.EmptyRoom, "有空位")
        now += 10 * 60 * 1000L + 1
        assertNull(MobileHomeSummaries.collect(cache)[AppRoute.EmptyRoom.id])
        assertEquals(2, MobileHomeSummaries.coupons(cache).entry()?.badge)
        now += 7 * 24 * 60 * 60 * 1000L
        assertNull(MobileHomeSummaries.coupons(cache).entry())
    }

    @Test fun nextBusExpiresWhileDirectoryAndReportRemainAvailable() {
        val cache = cache("public_cards")
        MobileHomeSummaries.push(cache, AppRoute.CampusBus, "09:30", "余 2 座")
        MobileHomeSummaries.push(cache, AppRoute.YellowPage, "12 个机构")
        MobileHomeSummaries.push(cache, AppRoute.TermReport, "已就绪")
        val initial = MobileHomeSummaries.collect(cache)
        assertEquals(HomeStat("09:30", "余 2 座"), initial[AppRoute.CampusBus.id])
        now += PublicHomeCards.BUS_MS + 1
        val later = MobileHomeSummaries.collect(cache)
        assertNull(later[AppRoute.CampusBus.id])
        assertEquals("12 个机构", later[AppRoute.YellowPage.id]?.value)
        assertEquals("已就绪", later[AppRoute.TermReport.id]?.value)
        now += MobileHomeSummaries.PUSHED_TTL_MS
        val expired = MobileHomeSummaries.collect(cache)
        assertNull(expired[AppRoute.YellowPage.id])
        assertNull(expired[AppRoute.TermReport.id])
    }

    @Test fun corruptDataDoesNotReplaceOtherRoutes() {
        val cache = cache("malformed")
        cache.writeJson("home_stat_coupon", "{")
        MobileHomeSummaries.push(cache, AppRoute.Library, "测试座位")
        val entries = MobileHomeSummaries.collect(cache)
        assertNull(entries[AppRoute.Coupon.id])
        assertEquals("测试座位", entries[AppRoute.Library.id]?.value)
    }
}
