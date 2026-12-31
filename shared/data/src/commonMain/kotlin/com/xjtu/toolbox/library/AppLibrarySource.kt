// l10n-ignore-file
package com.xjtu.toolbox.library

import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 图书馆座位，各端共用。所有操作走同一个 [service]，区域资料与校区切换才对得上。
 *
 * @param images 平面图缓存。
 * @param restoreScope 离开页面后还要把临时切走的校区切回来，要比页面活得久。
 * @param current 账号还是不是进页面时那个。
 */
class AppLibrarySource(
    private val service: LibraryService,
    private val images: LibraryPlanCache,
    private val restoreScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val current: () -> Boolean = { true },
) : LibrarySource {
    override val canBook = true
    override val hasSeatPlan = true
    override val keepsLog = true

    private suspend fun <T> withSession(block: suspend LibraryService.() -> T): T = withContext(Dispatchers.IO) {
        if (!current()) throw AccountSwitchedException("图书馆")
        val result = service.block()
        if (!current()) throw AccountSwitchedException("图书馆")
        result
    }

    override suspend fun campus() = withSession { getCurrentCampus() }
    override suspend fun areas(floorCode: String) = withSession { getFloorAreas(floorCode) }
    override suspend fun seats(areaCode: String) = withSession { getSeats(areaCode) }
    override suspend fun seatLayout(areaCode: String) = withSession { getSeatLayout(areaCode) }
    override suspend fun myBooking() = withSession { fetchMyBooking() }
    override suspend fun seatAvailability(qr: LibrarySeatQr) = withSession { service.seatAvailability(qr) }
    override fun areaStats() = service.cachedAreaStats
    override fun areaNameOf(areaCode: String) = service.areaNameOf(areaCode)
    override fun floorOfArea(areaCode: String) = service.floorOfArea(areaCode)
    override fun isForeignArea(areaName: String?) = service.isForeignArea(areaName)
    override suspend fun warmCampusAreas(campus: LibraryCampus) = withSession { service.warmCampusAreas(campus) }
    override suspend fun switchCampus(campus: LibraryCampus) = withSession { service.switchCampus(campus) }
    override suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean) =
        withSession { service.bookSeat(seatId, areaCode, autoSwap) }
    override suspend fun swapSeat(seatId: String, areaCode: String) = withSession { service.swapSeat(seatId, areaCode) }
    override suspend fun action(actionUrl: String) = withSession { executeAction(actionUrl) }

    override suspend fun planBase(areaCode: String) = withSession {
        images.get(LibraryPages.planImageNames(areaCode).getValue(null), service::getPlanImage)
    }

    override suspend fun planTiles(areaCode: String): Map<Int, ByteArray> = withSession {
        buildMap {
            for ((status, name) in LibraryPages.planImageNames(areaCode)) {
                if (status != null) images.get(name, service::getPlanImage)?.let { put(status, it) }
            }
        }
    }

    override fun restoreCampus(campus: LibraryCampus, onRestored: () -> Unit) {
        restoreScope.launch {
            if (!current()) return@launch
            val restored = try {
                withSession { service.switchCampus(campus, interactive = false) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                false // The shared page keeps its pending restore marker.
            }
            if (restored && current()) onRestored()
        }
    }
}
