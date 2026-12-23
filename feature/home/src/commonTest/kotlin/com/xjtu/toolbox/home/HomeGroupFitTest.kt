package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeGroupFitTest {
    private fun checkGrid(before: HomeLayout, after: HomeLayout) {
        assertEquals(before.groups.map { it.id }, after.groups.map { it.id })
        for (group in after.groups) {
            val original = before.group(group.id)!!
            assertEquals(original.tiles.associate { it.id to it.routeId }, group.tiles.associate { it.id to it.routeId })
            for (tile in group.tiles) {
                val source = original.tiles.single { it.id == tile.id }
                assertTrue(tile.w >= source.w && tile.h >= source.h)
                assertEquals(tile, HomeGridMath.clampToBoard(tile, grid = true))
                assertTrue(HomeGridMath.isFree(tile, group.tiles))
            }
            assertEquals(group.rows * HomeGridMath.COLUMNS, group.tiles.sumOf { it.area.toInt() }.toFloat(), group.title)
        }
        assertEquals(after, after.fitVisibleGroups())
    }

    @Test
    fun desktopGapsAreFilledWithoutChangingTheFeaturedCard() {
        val hidden = setOf(AppRoute.Certificates.id, AppRoute.StudentInfo.id, AppRoute.OfficialServices.id, AppRoute.SchoolLinks.id)
        val routes = AppServices.home.map { it.route.id }.toSet() - hidden
        val before = HomeLayoutDefaults.of(AccountType.UNDERGRADUATE, openableRouteIds = routes)
        val after = before.fitVisibleGroups()
        checkGrid(before, after)
        fun HomeLayout.card(route: AppRoute) = groups.flatMap { it.tiles }.single { it.routeId == route.id }
        val degree = before.card(AppRoute.DegreeProgress)
        assertEquals(degree, after.card(AppRoute.DegreeProgress))
        for (route in listOf(AppRoute.Judge, AppRoute.Transcript)) {
            assertEquals(before.card(route).copy(h = 2f), after.card(route))
            assertEquals(degree.y + degree.h, after.card(route).let { it.y + it.h })
        }
        assertEquals(before.card(AppRoute.Faculty).copy(w = 2f, h = 2f), after.card(AppRoute.Faculty))
    }

    @Test
    fun routeSubsetsAndSavedLayoutsKeepTheirVisibleCards() {
        for (type in AccountType.entries) {
            val full = HomeLayoutDefaults.of(type)
            val ids = AppServices.homeFor(type).map { it.route.id }
            for (n in 1..ids.size) {
                val shown = ids.take(n).toSet()
                val saved = full.copy(groups = full.groups.map { g -> g.copy(tiles = g.tiles.filter { it.routeId in shown }) })
                checkGrid(saved, saved.fitVisibleGroups())
                val fresh = HomeLayoutDefaults.of(type, openableRouteIds = shown)
                checkGrid(fresh, fresh.fitVisibleGroups())
            }
        }
    }
}
