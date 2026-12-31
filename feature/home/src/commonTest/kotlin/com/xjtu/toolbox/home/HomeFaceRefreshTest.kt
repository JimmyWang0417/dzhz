package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame

class HomeFaceRefreshTest {
    @Test
    fun changingOneStatKeepsOtherFacesEqualAndReusesOpenCallbacks() {
        val host = object : HomeHost {
            override val audience = AccountType.UNDERGRADUATE
            override val honoredCards = setOf(HomeCard.CATEGORY_STATS)
            override val greetingName = ""
            override val dateLabel = ""
            override val weekNumber = 1
            override var stats = emptyMap<String, HomeStat>()
        }
        val catalog = AppServices.homeFor(host.audience)
        val clicks = catalog.associate { it.route.id to TileClicks.of(host, it) }
        fun faces() = buildFaces(host, catalog, emptyMap(), host.honoredCards, clicks)

        val before = faces()
        val changed = AppRoute.Library.id
        host.stats = mapOf(changed to HomeStat("14:00"))
        val after = faces()

        assertEquals("14:00", after.getValue(changed).stat)
        assertEquals(before.keys, after.keys)
        assertEquals(setOf(changed), before.keys.filter { before[it] != after[it] }.toSet())
        for ((id, face) in before) {
            assertSame(assertNotNull(face.onOpenFrom), after.getValue(id).onOpenFrom, id)
        }
    }
}
