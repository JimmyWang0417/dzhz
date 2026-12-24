package com.xjtu.toolbox.library

import com.xjtu.toolbox.webvpn.WebVpnUtil
import com.xjtu.toolbox.webvpn.WebVpnUrl
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.Response

/** Adapts the existing OkHttp session to the library service shared with Harmony. */
class LibraryApi(private val session: LibrarySession) {
    val service = LibraryService(::exchange, session::onMyPage) { session.authExpired("图书馆") }

    private suspend fun exchange(call: LibraryRequest): LibraryResponse {
        LibraryRequests.checkedPath(call)
        val request = Request.Builder().url(call.url).apply {
            call.headers.forEach { (name, value) -> header(name, value) }
            call.form?.let { fields ->
                post(FormBody.Builder().apply { fields.forEach { (name, value) -> add(name, value) } }.build())
            }
        }.build()
        val response = when (call.mode) {
            LibraryRequest.Mode.CHANGE -> session.submitOnce(request)
            LibraryRequest.Mode.PROXY_COOKIE -> session.client.newCall(request).execute()
            else -> session.fetch(request)
        }
        return response.use {
            val image = call.mode == LibraryRequest.Mode.IMAGE
            val received = it.request.url.toString()
            LibraryResponse(canonical(received), it.code, if (image) "" else it.body.string(),
                if (image && it.isSuccessful) it.body.bytes() else byteArrayOf(), WebVpnUrl.isWebVpnUrl(received)) { header ->
                if (header.equals("Location", true)) it.header(header)?.let(it.request.url::resolve)
                    ?.toString()?.let(::canonical) else it.header(header)
            }
        }
    }

    private fun canonical(url: String): String = WebVpnUtil.fromVpnUrl(url)
        ?.takeIf { it.startsWith(LibraryPages.BASE_URL + "/") } ?: url

    companion object {
        val AREA_MAP = LibraryService.AREA_MAP
        val FLOORS = LibraryService.FLOORS
        val AREA_MAP_REVERSE = LibraryService.AREA_MAP_REVERSE

        fun filterScount(raw: Map<String, AreaStats>, known: Set<String> = emptySet()) =
            LibraryService.filterScount(raw, known)

        internal fun pageClue(response: Response, body: String) =
            LibraryService.pageClue(LibraryResponse(response.request.url.toString(), response.code, body), body)

        internal fun unexpectedPage(what: String, response: Response, body: String) =
            LibraryService.unexpectedPage(what, LibraryResponse(response.request.url.toString(), response.code, body), body)
    }

    val cachedAreaStats get() = service.cachedAreaStats
    suspend fun warmCampusAreas(campus: LibraryCampus) = service.warmCampusAreas(campus)
    fun isForeignArea(areaName: String?) = service.isForeignArea(areaName)
    fun knownAreaCodes() = service.knownAreaCodes()
    fun knownAreaNames() = service.knownAreaNames()
    fun areaNameOf(areaCode: String) = service.areaNameOf(areaCode)
    fun floorOfArea(areaCode: String) = service.floorOfArea(areaCode)
    suspend fun getFloorAreas(floorCode: String) = service.getFloorAreas(floorCode)
    suspend fun getCurrentCampus() = service.getCurrentCampus()
    suspend fun switchCampus(campus: LibraryCampus) = service.switchCampus(campus)
    suspend fun getSeats(areaCode: String) = service.getSeats(areaCode)
    suspend fun getSeatLayout(areaCode: String) = service.getSeatLayout(areaCode)
    suspend fun getPlanImage(name: String) = service.getPlanImage(name)
    suspend fun seatAvailability(qr: LibrarySeatQr) = service.seatAvailability(qr)
    suspend fun bookSeat(seatId: String, areaCode: String, autoSwap: Boolean = true) = service.bookSeat(seatId, areaCode, autoSwap)
    suspend fun swapSeat(seatId: String, areaCode: String) = service.swapSeat(seatId, areaCode)
    suspend fun fetchMyBooking() = service.fetchMyBooking()
    suspend fun getMyBooking() = service.getMyBooking()
    suspend fun executeAction(actionUrl: String) = service.executeAction(actionUrl)
}
