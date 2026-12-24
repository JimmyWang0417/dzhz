package com.xjtu.toolbox.venue

import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDateTime

class VenueAgentToolsTest {
    private val now = LocalDateTime(2026, 11, 4, 18, 30)
    private val today = "2026-11-04"

    private fun slot(time: String, area: String, free: Boolean, price: Double = 20.0, date: String = today) = AreaSlot(
        areaDetailId = 1, areaName = area, stockId = 1, timeSlot = time, price = price, date = date,
        allCount = 2, usingNum = 0, surplus = if (free) 1 else 0, serviceid = "1",
    )

    private val badminton = Venue(1, "文体中心一层羽毛球", "兴庆校区", advanceDay = 5)
    private val tennis = Venue(2, "风雨网球场", "兴庆校区", advanceDay = 2)

    private val evening = listOf(
        slot("17:00-18:00", "场地1", free = true),
        slot("19:00-20:00", "场地1", free = true),
        slot("19:00-20:00", "场地2", free = false),
        slot("19:00-20:00", "场地3", free = true),
        slot("20:00-21:00", "场地1", free = false),
    )

    private class Expired : RuntimeException("过期"), SessionExpiredFailure

    /** 只实现读场馆和时段；碰到预订、验证码、取消就抛，工具因此不可能悄悄写。 */
    private class Fake(val venues: List<Venue>, val slotsOf: (Int) -> List<AreaSlot>) : VenueSource {
        val asked = mutableListOf<Pair<Int, String>>()
        override suspend fun venues() = venues
        override suspend fun slots(serviceId: Int, date: String): List<AreaSlot> {
            asked += serviceId to date
            return slotsOf(serviceId)
        }
        override val canBook get() = error("只读")
        override val canCancel get() = error("只读")
        override val browserLoginUrl get() = error("只读")
        override suspend fun orders(page: Int, pageSize: Int) = error("只读")
        override fun paymentUrl(orderId: String) = error("只读")
        override suspend fun captcha(serviceId: Int) = error("只读")
        override fun prepareOrder(serviceId: Int, selections: List<AreaSlot>) = error("只读")
        override suspend fun submitBooking(serviceId: Int, pendingOrder: PendingOrder, captchaId: String, sliderTrackJson: String) = error("只读")
        override suspend fun cancelOrder(orderId: String) = error("只读")
        override suspend fun favorites() = error("只读")
        override suspend fun toggleFavorite(venueId: Int) = error("只读")
    }

    private fun fake(slotsOf: (Int) -> List<AreaSlot> = { evening }) = Fake(listOf(badminton, tennis), slotsOf)

    private suspend fun ask(source: VenueSource, args: String) =
        VenueAgentTools({ source }, { "login: ${it.message}" }, now = { now }).execute("get_venue_slots", args)

    @Test fun listsFreeAreasAndFullSlotsButNotEndedOnes() = runTest {
        val source = fake()
        val reply = ask(source, """{"venue":"羽毛球"}""")
        assertEquals(listOf(1 to today), source.asked)
        assertTrue("19:00-20:00 空 2 个：场地1、场地3；¥20" in reply, reply)
        assertTrue("full: 20:00-21:00" in reply, reply)
        assertFalse("17:00" in reply, reply)
    }

    @Test fun withoutKeywordOnlyListsVenues() = runTest {
        val source = fake()
        val reply = ask(source, "{}")
        assertTrue(badminton.name in reply && tennis.name in reply)
        assertEquals(emptyList(), source.asked)
    }

    @Test fun everyWordOfTheKeywordMustMatchNameOrAddress() = runTest {
        val source = fake()
        ask(source, """{"venue":"兴庆 网球"}""")
        assertEquals(listOf(2), source.asked.map { it.first })
        val missing = ask(fake(), """{"venue":"壁球"}""")
        assertTrue(missing.startsWith("error: not_found") && badminton.name in missing)
    }

    @Test fun timeRangeKeepsOnlySlotsInsideIt() = runTest {
        val reply = ask(fake(), """{"venue":"羽毛球","from":"20:00","to":"21:00"}""")
        assertTrue("free: none" in reply && "full: 20:00-21:00" in reply, reply)
        assertFalse("19:00-20:00" in reply, reply)
        assertTrue("slots_in_range: none" in ask(fake(), """{"venue":"羽毛球","from":"21:00"}"""))
    }

    @Test fun dateBeyondAVenuesOwnWindowIsNotQueried() = runTest {
        val source = fake { emptyList() }
        val reply = ask(source, """{"venue":"兴庆","date":"2026-11-07"}""")
        assertEquals(listOf(1 to "2026-11-07"), source.asked, "网球场只放到后天，大后天还没开放")
        assertTrue("not_open_yet; bookable_days_including_today: 3" in reply, reply)
        assertTrue("slots: none" in reply, reply)
    }

    @Test fun advanceDayDoesNotCountToday() = runTest {
        // 11-04 是星期三，advanceDay = 4 能订到星期天
        val source = Fake(listOf(Venue(41, "文体中心一楼羽毛球", advanceDay = 4))) { evening }
        assertFalse("not_open_yet" in ask(source, """{"venue":"羽毛球","date":"2026-11-08"}"""))
        assertEquals(listOf(41 to "2026-11-08"), source.asked)
        val beyond = ask(source, """{"venue":"羽毛球","date":"2026-11-09"}""")
        assertTrue("not_open_yet; bookable_days_including_today: 5" in beyond, beyond)
        assertEquals(1, source.asked.size)
        assertTrue("可提前 5 天（含今天）" in ask(source, "{}"))
    }

    @Test fun allEndedIsNotReportedAsFull() = runTest {
        val reply = ask(fake { evening.take(1) }, """{"venue":"羽毛球"}""")
        assertTrue("slots: all_ended" in reply, reply)
        assertFalse("full" in reply, reply)
    }

    @Test fun slotsEndingDuringTheRequestAreDropped() = runTest {
        var clock = LocalDateTime(2026, 11, 4, 19, 59)
        val source = fake { clock = LocalDateTime(2026, 11, 4, 20, 1); evening }
        val reply = VenueAgentTools({ source }, { "login" }, now = { clock }).execute("get_venue_slots", """{"venue":"羽毛球"}""")
        assertFalse("19:00-20:00" in reply, reply)
        assertTrue("full: 20:00-21:00" in reply, reply)
    }

    @Test fun oneVenueFailingKeepsTheOthers() = runTest {
        val reply = ask(fake { if (it == 1) error("断网") else evening }, """{"venue":"兴庆"}""")
        assertTrue("error: failed; action: slots; reason: 断网" in reply, reply)
        assertTrue("19:00-20:00 空 2 个" in reply, reply)
    }

    @Test fun tooManyMatchesNamesTheOnesNotQueried() = runTest {
        val source = Fake((1..7).map { Venue(it, "羽毛球$it") }) { evening }
        val reply = ask(source, """{"venue":"羽毛球"}""")
        assertEquals((1..5).toList(), source.asked.map { it.first })
        assertTrue("not_queried: 羽毛球6、羽毛球7" in reply, reply)
    }

    @Test fun badInputIsRejectedBeforeAnyRequest() = runTest {
        val source = fake()
        assertTrue(ask(source, """{"venue":"羽毛球","date":"下周"}""").startsWith("error: bad_format"))
        assertTrue(ask(source, """{"venue":"羽毛球","date":"2026-11-03"}""").startsWith("error: out_of_range"))
        assertTrue(ask(source, """{"venue":"羽毛球","from":"晚上"}""").startsWith("error: bad_format"))
        assertEquals(emptyList(), source.asked)
    }

    @Test fun loginFailureIsExplainedAndExpiryReachesTheLoop() = runTest {
        val tools = VenueAgentTools({ error("要短信") }, { "login: ${it.message}" }, now = { now })
        assertEquals("login: 要短信", tools.execute("get_venue_slots", """{"venue":"羽毛球"}"""))
        assertFailsWith<Expired> { ask(fake { throw Expired() }, """{"venue":"羽毛球"}""") }
    }
}
