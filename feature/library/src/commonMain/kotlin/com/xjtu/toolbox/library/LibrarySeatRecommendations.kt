package com.xjtu.toolbox.library

import com.xjtu.toolbox.library.l10n.LibraryStringsTable

internal enum class RecommendationReason { SOCKET, COMFORT, LAST, NEARBY, FREE }

internal data class SeatRecommendation(
    val areaCode: String,
    val seatId: String,
    val reason: RecommendationReason,
) {
    fun label(strings: LibraryStringsTable): String = when (reason) {
        RecommendationReason.SOCKET -> strings.recommendationSocket(seatId)
        RecommendationReason.COMFORT -> strings.recommendationComfort(seatId)
        RecommendationReason.LAST -> strings.recommendationLast(seatId)
        RecommendationReason.NEARBY -> strings.recommendationNearby(seatId)
        RecommendationReason.FREE -> strings.recommendationFree(seatId)
    }
}

/** 当前区域的推荐只使用已确认的座位状态。跨区域可以推荐同校区上次座位的查询结果。 */
internal fun seatRecommendations(
    areaCode: String,
    plan: PlanDockContext?,
    list: List<SeatInfo>,
    mySeatId: String?,
    last: SeatSuggestion?,
    campus: LibraryCampus,
): List<SeatRecommendation> {
    if (areaCode.isEmpty() || plan?.fresh == false) return emptyList()
    val planSeats = plan?.seats.orEmpty()
    val states = if (plan != null) planSeats.associate { it.seatId to SeatOccupancy.of(it) }
    else list.associate { it.seatId to SeatOccupancy.of(it) }
    val free = planSeats.filter { it.available && it.seatId != mySeatId }
    val socket = plan?.let { bestSocketSeat(free, it.comfort, it.hasSocket) }
    val comfortable = plan?.let { SeatComfort.best(free.filter { seat -> seat != socket }, it.comfort, 1).firstOrNull() }
    val history = last?.takeIf { it.seat.campusId == campus.id }?.let {
        if (it.seat.areaCode == areaCode) suggestSeat(it.seat, campus, states) else it
    }
    return buildList {
        socket?.let { add(SeatRecommendation(areaCode, it.seatId, RecommendationReason.SOCKET)) }
        comfortable?.let { add(SeatRecommendation(areaCode, it.seatId, RecommendationReason.COMFORT)) }
        history?.recommendation()?.let(::add)
        // 列表和无标注的地图也能给出一个空位，设施与舒适度只在有依据时标注。
        if (none { it.areaCode == areaCode }) {
            val seatId = states.entries.firstOrNull { it.value == SeatOccupancy.FREE && it.key != mySeatId }?.key
            if (seatId != null) add(SeatRecommendation(areaCode, seatId, RecommendationReason.FREE))
        }
    }.distinctBy { it.areaCode to it.seatId }
}

private fun SeatSuggestion.recommendation(): SeatRecommendation? = when (this) {
    is SeatSuggestion.Free -> SeatRecommendation(seat.areaCode, seat.seatId, RecommendationReason.LAST)
    is SeatSuggestion.Taken -> nearby.firstOrNull()?.let { SeatRecommendation(seat.areaCode, it, RecommendationReason.NEARBY) }
    else -> null
}

internal fun bestSocketSeat(
    seats: List<PlanSeat>,
    comfort: Map<String, SeatComfort.Comfort>,
    hasSocket: (PlanSeat) -> Boolean,
): PlanSeat? = seats.asSequence().filter(hasSocket).maxByOrNull { comfort[it.seatId]?.score ?: 0f }
