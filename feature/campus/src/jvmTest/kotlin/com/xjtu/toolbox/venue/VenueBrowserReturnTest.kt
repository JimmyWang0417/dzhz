package com.xjtu.toolbox.venue

import com.xjtu.toolbox.nav.PendingBrowserReturn
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VenueBrowserReturnTest {
    private val dispatcher = StandardTestDispatcher()
    private var epoch = 1L
    private val source = Fixture()

    @Before fun setUp() { Dispatchers.setMain(dispatcher) }
    @After fun tearDown() { Dispatchers.resetMain() }
    private fun flush() = dispatcher.scheduler.runCurrent()

    private fun ordersPage(): VenueViewModel {
        val vm = VenueViewModel(source, PendingBrowserReturn { epoch })
        vm.loadOrdersOnce()
        flush()
        return vm
    }

    @Test fun paymentOrDismissalRefreshesOnceWhenVisibleWithoutReplayingAnAction() {
        val vm = ordersPage()
        val before = checkNotNull(vm.orders).single()
        assertTrue(vm.beginPayment(before.orderId))
        vm.refreshAfterPayment(visible = false, resumed = true)
        vm.refreshAfterPayment(visible = true, resumed = false)
        flush()
        assertEquals(listOf(1), source.pages)
        vm.refreshAfterPayment(visible = true, resumed = true)
        vm.refreshAfterPayment(visible = true, resumed = true)
        assertTrue(checkNotNull(vm.orders).isEmpty())
        flush()
        assertEquals(listOf(1, 1), source.pages)
        assertTrue(vm.beginPayment(before.orderId)) // The user returned without paying.
        source.order = before.copy(status = 1)
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(listOf(1, 1, 1), source.pages)
        assertFalse(checkNotNull(vm.orders).single().canPay)
        assertFalse(vm.beginPayment(before.orderId))
        vm.cancelOrder(before)
        flush()
        assertEquals(0, source.cancels)
        assertEquals(0, source.bookings)
    }

    @Test fun anEarlierReadCannotReinstateTheUnpaidCardDuringTheReturnRefresh() {
        val vm = ordersPage()
        val old = CompletableDeferred<Unit>()
        source.wait = old
        vm.loadOrders()
        flush()
        assertTrue(vm.beginPayment(source.order.orderId))
        vm.refreshAfterPayment(visible = true, resumed = true)
        source.order = source.order.copy(status = 2)
        val fresh = CompletableDeferred<Unit>()
        source.wait = fresh
        old.complete(Unit)
        flush()
        assertTrue(checkNotNull(vm.orders).isEmpty())
        fresh.complete(Unit)
        flush()
        assertEquals(listOf(1, 1, 1), source.pages)
        assertFalse(checkNotNull(vm.orders).single().canCancel)
    }

    @Test fun accountSwitchBeforeReturningPreventsPaymentCancelAndRefresh() {
        val vm = ordersPage()
        val order = checkNotNull(vm.orders).single()
        assertTrue(vm.beginPayment(order.orderId))
        epoch++
        vm.refreshAfterPayment(visible = true, resumed = true)
        assertFalse(vm.beginPayment(order.orderId))
        vm.cancelOrder(order)
        flush()
        assertEquals(listOf(1), source.pages)
        assertEquals(0, source.cancels)
    }

    @Test fun cancelledOrderCannotBePaidOrCancelledAgainWhileRereading() {
        val vm = ordersPage()
        val order = checkNotNull(vm.orders).single()
        source.wait = CompletableDeferred()
        vm.cancelOrder(order)
        flush()
        assertFalse(vm.beginPayment(order.orderId))
        vm.cancelOrder(order)
        source.wait!!.complete(Unit)
        flush()
        assertEquals(1, source.cancels)
        assertFalse(checkNotNull(vm.orders).single().canCancel)
    }

    @Test fun accountSwitchInvalidatesInFlightRead() {
        val vm = ordersPage()
        val order = checkNotNull(vm.orders).single()
        assertTrue(vm.beginPayment(order.orderId))
        source.wait = CompletableDeferred()
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        epoch++
        source.wait!!.complete(Unit)
        flush()
        assertTrue(checkNotNull(vm.orders).isEmpty())
        assertFalse(vm.beginPayment(order.orderId))
        vm.cancelOrder(order)
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(listOf(1, 1), source.pages)
        assertEquals(0, source.cancels)
    }

    @Test fun payingFromTheBookingResultClearsReservedSlotsEvenIfPaymentIsCancelled() {
        val vm = VenueViewModel(source, PendingBrowserReturn { epoch })
        vm.openVenue(Venue(1, "fixture"))
        vm.selectDate(LocalDate(2099, 1, 1))
        flush()
        vm.toggleSlot(vm.availableSlots.single())
        vm.startBooking()
        flush()
        vm.submitBooking(SliderResult(1, 1, 1, 1, "", "", emptyList()))
        flush()
        assertFalse(vm.beginPayment("unrelated"))
        assertTrue(vm.beginPayment(source.order.orderId))
        assertNull(vm.bookingResult)
        assertTrue(vm.selectedSlots.isEmpty())
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(1, source.bookings)
        assertEquals(listOf(1, 1), source.pages)
    }

    @Test fun browserReturnReadsThroughPreviouslyVisibleOrderAndResumesPaging() {
        source.pageCount = 3
        val vm = ordersPage()
        vm.loadOrders(reset = false)
        flush()
        assertTrue(vm.beginPayment("order2"))
        source.paidPage = 2
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(listOf(1, 2, 1, 2), source.pages)
        assertEquals(listOf("fixture", "order2"), checkNotNull(vm.orders).map { it.orderId })
        assertFalse(vm.beginPayment("order2"))
        vm.loadOrders(reset = false)
        flush()
        assertEquals(3, source.pages.last())
        assertEquals(3, checkNotNull(vm.orders).size)
        assertEquals(0, source.bookings)
        assertEquals(0, source.cancels)
    }

    @Test fun earlierPageHitAndAccountSwitchStopReturnPaging() {
        source.pageCount = 3
        val vm = ordersPage()
        repeat(2) { vm.loadOrders(reset = false); flush() }
        assertTrue(vm.beginPayment("order3"))
        source.order = source.order.copy(orderId = "order3")
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(listOf(1, 2, 3, 1), source.pages)
        vm.loadOrders(reset = false)
        flush()
        assertTrue(vm.beginPayment("order2"))
        source.onPage = { if (it == 1) epoch++ }
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertEquals(listOf(1, 2, 3, 1, 2, 1), source.pages)
        assertTrue(checkNotNull(vm.orders).isEmpty())
    }

    @Test fun returningFromPaymentCannotReplayTheOldSliderCallback() {
        val vm = preparedVenue()
        val slider = SliderResult(1, 1, 1, 1, "", "", emptyList())
        vm.submitBooking(slider)
        flush()
        assertTrue(vm.beginPayment(source.order.orderId))
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        vm.submitBooking(slider)
        flush()
        assertEquals(1, source.bookings)
        assertNull(vm.bookingResult)
    }

    @Test fun accountChangeBeforeDispatchOrBeforeReplyCannotOpenPayment() {
        val vm = preparedVenue()
        val slider = SliderResult(1, 1, 1, 1, "", "", emptyList())
        vm.submitBooking(slider)
        epoch++
        flush()
        assertEquals(0, source.bookings)
        assertNull(vm.bookingResult)

        val second = preparedVenue()
        source.onBooking = { epoch++ }
        second.submitBooking(slider)
        flush()
        assertEquals(1, source.bookings)
        assertNull(second.bookingResult)
        assertTrue(source.pages.isEmpty())
    }

    @Test fun retryAfterFailedReturnReadsThroughTheTargetWithoutRestoringStaleActions() {
        source.pageCount = 2
        val vm = ordersPage()
        vm.loadOrders(reset = false)
        flush()
        assertTrue(vm.beginPayment("order2"))
        source.onPage = { if (it == 2) error("offline fixture") }
        vm.refreshAfterPayment(visible = true, resumed = true)
        flush()
        assertTrue(checkNotNull(vm.orders).isEmpty())
        assertTrue(vm.ordersError != null)
        assertFalse(vm.beginPayment("order2"))
        source.onPage = {}
        source.paidPage = 2
        vm.loadOrders()
        flush()
        assertEquals(listOf(1, 2, 1, 2, 1, 2), source.pages)
        assertNull(vm.ordersError)
        assertFalse(checkNotNull(vm.orders).last().canPay)
        assertEquals(0, source.bookings)
        assertEquals(0, source.cancels)
    }

    @Test fun captchaCannotDispatchAfterDismissalOrPublishAfterAnAccountChange() {
        val vm = preparedVenue()
        vm.reloadCaptcha()
        vm.closeCaptcha()
        flush()
        assertEquals(1, source.captchas)
        vm.startBooking()
        source.onCaptcha = { epoch++ }
        flush()
        assertEquals(2, source.captchas)
        assertNull(vm.captchaData)
        assertFalse(vm.showCaptcha)
        assertFalse(vm.captchaLoading)
        vm.reloadCaptcha()
        vm.startBooking()
        flush()
        assertEquals(2, source.captchas)
    }

    @Test fun lostReceiptRefreshesOrdersAndClearsSelectionWithoutRepeatingTheBooking() {
        val vm = preparedVenue()
        source.onBooking = { error("offline") }
        vm.submitBooking(SliderResult(1, 1, 1, 1, "", "", emptyList()))
        flush()
        assertTrue(vm.bookingResult?.outcomeUnknown == true)
        assertFalse(vm.beginPayment(source.order.orderId))
        vm.dismissResult()
        vm.loadOrdersOnce()
        flush()
        assertTrue(vm.selectedSlots.isEmpty())
        assertEquals(listOf(1), source.pages)
        assertEquals(1, source.bookings)
    }

    @Test fun dismissingAnInFlightBookingCannotStartAnotherChallenge() {
        val vm = preparedVenue()
        vm.submitBooking(SliderResult(1, 1, 1, 1, "", "", emptyList()))
        vm.closeCaptcha()
        vm.startBooking()
        assertFalse(vm.showCaptcha)
        flush()
        assertEquals(1, source.bookings)
        assertEquals(1, source.captchas)
        assertTrue(vm.bookingResult?.success == true)
    }

    private fun preparedVenue(): VenueViewModel {
        val vm = VenueViewModel(source, PendingBrowserReturn { epoch })
        vm.openVenue(Venue(1, "fixture"))
        vm.selectDate(LocalDate(2099, 1, 1))
        flush()
        vm.toggleSlot(vm.availableSlots.single())
        vm.startBooking()
        flush()
        return vm
    }

    private class Fixture : VenueSource {
        var onBooking: () -> Unit = {}
        var pageCount = 1
        var paidPage: Int? = null
        var onPage: (Int) -> Unit = {}
        var order = OrderInfo("fixture", 0, "", 5.0, emptyList())
        var wait: CompletableDeferred<Unit>? = null
        val pages = mutableListOf<Int>()
        var cancels = 0
        var bookings = 0
        override val canBook = true
        override val canCancel = true
        override val browserLoginUrl = ""
        override fun paymentUrl(orderId: String): String = error("no real browser")
        override suspend fun venues() = emptyList<Venue>()
        override suspend fun favorites() = emptySet<Int>()
        override suspend fun toggleFavorite(venueId: Int): Boolean = error("unused")
        override suspend fun slots(serviceId: Int, date: String) =
            listOf(AreaSlot(1L, "fixture", 1L, "10:00-11:00", order.price, date, 1, 0, 1, serviceId.toString()))
        override fun prepareOrder(serviceId: Int, selections: List<AreaSlot>) = PendingOrder("{}")
        var captchas = 0
        var onCaptcha: () -> Unit = {}
        override suspend fun captcha(serviceId: Int): CaptchaData {
            captchas++
            onCaptcha()
            return CaptchaData("fixture", "", "", 1, 1, 1, 1)
        }
        override suspend fun submitBooking(
            serviceId: Int, pendingOrder: PendingOrder, captchaId: String, sliderTrackJson: String,
        ): BookingResult {
            bookings++
            onBooking()
            return BookingResult(true, order.orderId, order.price)
        }
        override suspend fun orders(page: Int, pageSize: Int): OrderPage {
            pages += page
            onPage(page)
            val snapshot = if (page == 1) order else order.copy(orderId = "order$page", status = if (paidPage == page) 1 else 0)
            wait?.await()
            return OrderPage(listOf(snapshot), page, pageSize, hasMore = page < pageCount)
        }
        override suspend fun cancelOrder(orderId: String): OrderActionResult {
            cancels++
            order = order.copy(status = 2)
            return OrderActionResult(true, "")
        }
    }
}
