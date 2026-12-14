package com.xjtu.toolbox.demo

import com.xjtu.toolbox.library.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlin.time.Clock

@Suppress("UNUSED_PARAMETER")
class DemoLibrarySource(clock: Clock) : LibrarySource {
    // 不编真实账号没有的功能（#949）：图书馆页没有「在借」，演示账号也不给
    private data class Booking(val area: String, val seat: String)
    private val booking = MutableStateFlow<Booking?>(null)
    val currentBooking: kotlinx.coroutines.flow.Flow<MyBookingInfo?> = booking.map { bookingInfo() }
    private var selectedCampus = LibraryCampus.DEFAULT
    private val floors = LibraryCampus.entries.flatMap { it.floorCodes }
    override val canBook = true
    override val hasSeatPlan = false
    override suspend fun campus() = selectedCampus
    override suspend fun switchCampus(campus: LibraryCampus): Boolean {
        selectedCampus = campus
        return true
    }
    override suspend fun areas(floorCode: String) = if (floorCode in floors) listOf("东区", "西区").associateBy { "$floorCode-$it" } else emptyMap()
    private fun seatList(area: String): List<SeatInfo> = (1..16).map { number ->
        val id = "${if (area.endsWith("东区")) 'A' else 'B'}${number.toString().padStart(2, '0')}"
        SeatInfo(id, area.endsWith("东区") && number <= 8 && booking.value != Booking(area, id))
    }
    override suspend fun seats(areaCode: String): SeatResult = if (floorOfArea(areaCode) != null) {
        SeatResult.Success(seatList(areaCode), areaStats())
    } else SeatResult.Error("没有找到该区域")
    override suspend fun seatLayout(areaCode: String) = SeatLayout(emptyList())
    override suspend fun planBase(areaCode: String): ByteArray? = null
    override suspend fun planTiles(areaCode: String): Map<Int, ByteArray> = emptyMap()
    fun bookingInfo(): MyBookingInfo? = booking.value?.let {
        MyBookingInfo(it.seat, areaNameOf(it.area), "已预约", mapOf("取消预约" to CANCEL))
    }
    override suspend fun myBooking() = Result.success(bookingInfo())
    override suspend fun seatAvailability(qr: LibrarySeatQr): LibrarySeatStatus =
        seatList(qr.areaCode).firstOrNull { floorOfArea(qr.areaCode) != null && it.seatId == qr.seat }
            ?.let { LibrarySeatStatus.Known(if (it.available) "座位空闲" else "座位已被预约") } ?: LibrarySeatStatus.NotFound
    override fun areaStats(): Map<String, AreaStats> = floors.flatMap { listOf("$it-东区", "$it-西区") }.associateWith { area ->
        val seats = seatList(area)
        AreaStats(seats.count { it.available }, seats.size)
    }
    override fun areaNameOf(areaCode: String): String {
        val floor = floorOfArea(areaCode) ?: return areaCode
        val campus = LibraryCampus.entries.first { floor in it.floorCodes }
        return "${campus.displayName}${campus.floorLabel(floor)}${areaCode.substringAfterLast('-')}"
    }
    override fun floorOfArea(areaCode: String) = areaCode.substringBefore('-').takeIf { it in floors && areaCode.substringAfter('-') in setOf("东区", "西区") }
    override fun isForeignArea(areaName: String?) = LibraryCampus.entries.any { it != selectedCampus && areaName?.startsWith(it.displayName) == true }
    override suspend fun warmCampusAreas(campus: LibraryCampus) = Unit
    override suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean): BookResult {
        val previous = booking.value
        if (previous != null && !autoSwap) return BookResult(false, "请先取消已有预约")
        if (floorOfArea(areaCode) !in selectedCampus.floorCodes || seatList(areaCode).none { it.seatId == seatId && it.available }) {
            return BookResult(false, "座位已被占用或不存在")
        }
        return if (booking.compareAndSet(previous, Booking(areaCode, seatId))) BookResult(true, "预约成功")
        else BookResult(false, "预约已变化，请刷新")
    }
    override suspend fun swapSeat(seatId: String, areaCode: String) = bookSeat(seatId, areaCode, true)
    override suspend fun action(actionUrl: String): BookResult {
        val current = booking.value
        if (actionUrl != CANCEL || current == null || !booking.compareAndSet(current, null)) return BookResult(false, "没有可取消的预约")
        return BookResult(true, "已取消预约")
    }
    override fun restoreCampus(campus: LibraryCampus, onRestored: () -> Unit) {
        selectedCampus = campus
        onRestored()
    }
    private companion object { const val CANCEL = "demo:library/cancel" }
}
