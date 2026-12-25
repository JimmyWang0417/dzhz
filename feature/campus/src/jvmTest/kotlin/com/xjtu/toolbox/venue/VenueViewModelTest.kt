package com.xjtu.toolbox.venue

import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.plus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class VenueViewModelTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private class Source : VenueSource {
        val asked = mutableListOf<Pair<Int, String>>()
        override val canBook = true
        override val canCancel = true
        override val browserLoginUrl = ""
        override suspend fun venues() = emptyList<Venue>()
        override suspend fun slots(serviceId: Int, date: String): List<AreaSlot> { asked += serviceId to date; return emptyList() }
        override suspend fun orders(page: Int, pageSize: Int): OrderPage = error("用不到")
        override fun paymentUrl(orderId: String) = ""
        override suspend fun captcha(serviceId: Int): CaptchaData = error("用不到")
        override fun prepareOrder(serviceId: Int, selections: List<AreaSlot>): PendingOrder = error("用不到")
        override suspend fun submitBooking(serviceId: Int, pendingOrder: PendingOrder, captchaId: String, sliderTrackJson: String): BookingResult = error("用不到")
        override suspend fun cancelOrder(orderId: String): OrderActionResult = error("用不到")
        override suspend fun favorites() = emptySet<Int>()
        override suspend fun toggleFavorite(venueId: Int) = false
    }

    @Test
    fun `换到可订天数少的场馆：上一个场馆选的日期不在这里时回到今天`() {
        val source = Source()
        val vm = VenueViewModel(source)
        val today = todayOnCampus()
        vm.openVenue(Venue(1, "羽毛球", advanceDay = 7))
        vm.selectDate(today.plus(5, DateTimeUnit.DAY))
        vm.closeVenue()
        vm.openVenue(Venue(2, "网球", advanceDay = 2))
        assertEquals(today, vm.selectedDate)
        assertEquals(2 to today.toString(), source.asked.last())

        // 新场馆也能订的日期照旧留着
        vm.selectDate(today.plus(1, DateTimeUnit.DAY))
        vm.closeVenue()
        vm.openVenue(Venue(1, "羽毛球", advanceDay = 7))
        assertEquals(today.plus(1, DateTimeUnit.DAY), vm.selectedDate)
    }
}
