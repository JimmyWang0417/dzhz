package com.xjtu.toolbox.library

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LibrarySeatRecommendationsTest {
    private val campus = LibraryCampus.XINGQING
    private val area = "west3B"

    @Test
    fun `有插座的空位排在前面并跳过自己的座位`() {
        val seats = listOf(seat("037"), seat("038"), seat("039", PlanSeat.INSIDE))
        val plan = PlanDockContext(true, seats, null, { true }, emptyMap())
        val recommendations = seatRecommendations(area, plan, emptyList(), "037", null, campus)

        assertEquals(listOf(SeatRecommendation(area, "038", RecommendationReason.SOCKET)), recommendations)
    }

    @Test
    fun `未刷新的平面图不推荐缓存里的空位`() {
        val plan = PlanDockContext(false, listOf(seat("038")), null, { true }, emptyMap())
        assertTrue(seatRecommendations(area, plan, emptyList(), null, null, campus).isEmpty())
    }

    @Test
    fun `上次座位已占用时按当前列表推荐相邻空位`() {
        val last = SeatSuggestion.Free(LastSeat(campus.id, area, "038"))
        val list = listOf(SeatInfo("038", false), SeatInfo("039", true), SeatInfo("040", true))
        val recommendations = seatRecommendations(area, null, list, null, last, campus)

        assertEquals(listOf(SeatRecommendation(area, "039", RecommendationReason.NEARBY)), recommendations)
    }

    @Test
    fun `没有历史和设施数据时显示能定位的空位`() {
        val list = listOf(SeatInfo("037", false), SeatInfo("038", true))
        assertEquals(
            listOf(SeatRecommendation(area, "038", RecommendationReason.FREE)),
            seatRecommendations(area, null, list, null, null, campus),
        )
    }

    private fun seat(id: String, status: Int = PlanSeat.FREE) = PlanSeat(seatId = id, status = status)
}
