package com.xjtu.toolbox.venue

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.VenueEndpoint
import com.xjtu.toolbox.auth.executeBusinessRequest

class VenueApi(site: SiteSession) {
    class VenueApiException(message: String) : RuntimeException(message)

    companion object {
        const val PAYMENT_BASE = VenueApiCore.PAYMENT_BASE
        const val BROWSER_LOGIN_URL = VenueApiCore.BROWSER_LOGIN_URL
    }

    internal val core = VenueApiCore(
        execute = { request ->
            site.executeBusinessRequest(request, readOnly = VenueEndpoint.canReplay(request)).use {
                VenueResponse(it.code, it.body.string(), it.header("Content-Type").orEmpty())
            }
        },
        loginEpoch = { site.loginEpoch },
        decodeGbk = { String(it, charset("GBK")) },
        noticeError = ::VenueApiException,
    )

    suspend fun fetchVenueList() = core.fetchVenueList()
    suspend fun fetchAvailableSlots(serviceid: Int, date: String) = core.fetchAvailableSlots(serviceid, date)
    suspend fun generateCaptcha(serviceid: Int) = core.generateCaptcha(serviceid)
    fun prepareOrder(serviceid: Int, selections: List<AreaSlot>) = core.prepareOrder(serviceid, selections)
    suspend fun submitBooking(serviceid: Int, pendingOrder: PendingOrder, captchaId: String, sliderTrackJson: String) =
        core.submitBooking(serviceid, pendingOrder, captchaId, sliderTrackJson)
    suspend fun fetchOrders(page: Int = 1, pageSize: Int = 20) = core.fetchOrders(page, pageSize)
    suspend fun cancelOrder(orderId: String) = core.cancelOrder(orderId)
    fun paymentUrl(orderId: String) = core.paymentUrl(orderId)
}
