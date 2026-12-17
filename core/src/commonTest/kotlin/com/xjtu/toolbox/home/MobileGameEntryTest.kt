package com.xjtu.toolbox.home

import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.MobileGame
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import kotlin.test.*

class MobileGameEntryTest {
    @Test fun hubAndSevenPagesRetainMobileSwipeAndPlaytimeRules() {
        val titles = GameStore.titles
        assertEquals(7, titles.size)
        assertEquals(titles.keys + AppRoute.Games.id, MobileGame.pages.keys.map { it.id }.toSet())
        assertEquals(listOf("2048", "合成", "方块", "跳一跳", "五子棋", "围棋", "象棋"),
            MobileGame.entries.mapNotNull { it.counter })
        assertEquals(listOf(AppRoute.Games, AppRoute.Game2048),
            MobileGame.entries.filterNot { it.disableSwipe }.map { it.route })
        for (id in titles.keys) assertTrue(appRouteOf(id) in MobileGame.pages)
    }

    @Test fun recentPlaysKeepOrderAndReturnToTheSelectedPage() {
        assertNull(MobileHomeSummaries.recentGames(listOf("removed")) { fail() })
        val ids = listOf(AppRoute.GameHop.id, "removed", AppRoute.GameGo.id)
        val stat = assertNotNull(MobileHomeSummaries.recentGames(ids) { "stats-$it" })
        assertEquals("继续玩 跳一跳", stat.value)
        assertEquals("最近玩过", stat.detail)
        assertEquals(listOf(AppRoute.GameHop, AppRoute.GameGo),
            stat.lines.map { appRouteOf(it.link!!.removePrefix("app:")) })
        assertEquals("stats-${AppRoute.GameGo.id}", stat.lines.last().detail)
    }
}
