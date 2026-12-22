package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.*

class HomeFeedSpecTest {
    private fun feed(spec: HomeFeedSpec) = HomeFeed(spec) { error("metadata checks must not fetch") }

    @Test fun refreshAudienceMatchesTheServiceCatalogEvenForHiddenTiles() {
        val feeds = HomeFeedSpec.entries.map(::feed)
        val ids = feeds.map { it.route.id }
        assertEquals(ids.size, ids.distinct().size)
        assertTrue(AppServices.all.map { it.route.id }.containsAll(ids))
        for (type in AccountType.entries) {
            val visible = AppServices.visibleFor(type).map { it.route.id }.toSet()
            assertEquals(ids.filter { it in visible }, feeds.filter { it.appliesTo(type) }.map { it.route.id })
        }
        for (spec in listOf(HomeFeedSpec.DEGREE, HomeFeedSpec.CHECKINS)) {
            assertFalse(feed(spec).appliesTo(AccountType.POSTGRADUATE))
            assertTrue(feed(spec).appliesTo(AccountType.UNDERGRADUATE))
        }
        assertTrue(feed(HomeFeedSpec.COUPON).appliesTo(AccountType.POSTGRADUATE))
        assertTrue(feed(HomeFeedSpec.ATTENDANCE).appliesTo(AccountType.POSTGRADUATE))
    }

    @Test fun earlyRefreshChecksTheCardSiteAndKeepsPublicSourcesIndependent() {
        val degree = feed(HomeFeedSpec.DEGREE)
        assertEquals(24 * 60 * 60_000L, degree.interval(true, null) { it == LoginType.JWAPP })
        assertEquals(30_000L, degree.interval(false, AppRoute.DegreeProgress) { it == LoginType.JWXT })
        assertEquals(30_000L, feed(HomeFeedSpec.BUS).interval(true, null) { error("public") })
        assertEquals(listOf(HomeFeedSpec.LIBRARY), HomeFeedSpec.entries.filter { feed(it).ttlNow != null })
    }
}
