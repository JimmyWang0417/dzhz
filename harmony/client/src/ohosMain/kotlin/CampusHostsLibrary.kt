package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.inbox.OwnInbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal class PhoneLibrary(
    accounts: KtorAccounts,
    private val epoch: Long,
    private val account: String?,
    private val scope: CoroutineScope,
) : LibrarySource {
    private val service = LibraryService(
        exchange = { request -> accounts.withAccount(epoch) { it.libraryRequest(request) } },
        onMyPage = { html, url, booking ->
            if (isCurrent()) {
                LibraryLog.recordCards(account, LibraryPages.parseCards(html, url))
                LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText)
            }
        },
    )

    override val canBook = true
    override val hasSeatPlan = true
    override suspend fun campus() = service.getCurrentCampus()
    override suspend fun areas(floorCode: String) = service.getFloorAreas(floorCode)
    override suspend fun seats(areaCode: String) = service.getSeats(areaCode)
    override suspend fun seatLayout(areaCode: String) = service.getSeatLayout(areaCode)
    override suspend fun myBooking() = service.fetchMyBooking()
    override suspend fun seatAvailability(qr: LibrarySeatQr) = service.seatAvailability(qr)
    override fun areaStats() = service.cachedAreaStats
    override fun areaNameOf(areaCode: String) = service.areaNameOf(areaCode)
    override fun floorOfArea(areaCode: String) = service.floorOfArea(areaCode)
    override fun isForeignArea(areaName: String?) = service.isForeignArea(areaName)
    override suspend fun warmCampusAreas(campus: LibraryCampus) = service.warmCampusAreas(campus)
    override suspend fun switchCampus(campus: LibraryCampus) = service.switchCampus(campus)
    override suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean) = service.bookSeat(seatId, areaCode, autoSwap)
    override suspend fun swapSeat(seatId: String, areaCode: String) = service.swapSeat(seatId, areaCode)
    override suspend fun action(actionUrl: String) = service.executeAction(actionUrl)

    override suspend fun planBase(areaCode: String) =
        service.getPlanImage(LibraryPages.planImageNames(areaCode).getValue(null))

    override suspend fun planTiles(areaCode: String): Map<Int, ByteArray> = buildMap {
        for ((status, name) in LibraryPages.planImageNames(areaCode)) {
            if (status != null) service.getPlanImage(name)?.let { put(status, it) }
        }
    }

    override fun restoreCampus(campus: LibraryCampus, onRestored: () -> Unit) {
        scope.launch {
            if (!isCurrent()) return@launch
            try {
                if (service.switchCampus(campus, interactive = false) && isCurrent()) onRestored()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // The shared page retains the pending restore marker for the next visit.
            }
        }
    }

    fun publishBooking(booking: MyBookingInfo?, desk: Boolean) {
        if (!isCurrent()) return
        LibraryLog.recordStatus(account, booking?.area, booking?.seatId, booking?.statusText, desk)
        OwnInbox.publishLibrary(booking, account)
    }

    private fun isCurrent() = account != null && AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == account
}
