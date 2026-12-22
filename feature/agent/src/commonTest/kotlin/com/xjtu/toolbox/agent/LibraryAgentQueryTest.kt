package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class LibraryAgentQueryTest {
    private val reservation = Result.success(MyBookingInfo("101", "北楼", "使用中", mapOf("cancel" to "PRIVATE_URL")))
    private val empty = buildJsonObject {}
    private var requests = 0
    private val query = LibraryAgentQuery(
        { requests++; mapOf("n" to "北楼") },
        { mapOf("n" to AreaStats(1, 2)) },
        emptyMap(),
        { code ->
            assertEquals("n", code)
            SeatResult.Success(listOf(SeatInfo("003", true), SeatInfo("012", false)))
        },
        { "plan.png" to SeatLayout(listOf(PlanSeat(seatId = "003"))) },
    )

    @Test fun queryShowsBookingAndCapacityWithoutActionUrls() = runTest {
        val result = query.readOnly(empty, LibraryCampus.YANTA, reservation)
        assertContains(result.text, "座位 101")
        assertContains(result.text, "空闲 1 / 2")
        assertFalse("PRIVATE_URL" in result.text)
        assertFalse("PRIVATE_URL" in result.widget.toString())
        assertEquals(1, assertIs<LibraryWidget>(result.widget).areas.size)
    }

    @Test fun onlyAvailableSeatsListedAndPlanIsLocal() = runTest {
        val result = query.readOnly(buildJsonObject { put("area", "北楼") }, LibraryCampus.YANTA, reservation)
        assertContains(result.text, "003")
        assertFalse("012" in result.text)
        assertFalse("plan.png" in result.text)
        assertEquals("plan.png", assertIs<LibraryWidget>(result.widget).imageName)
    }

    @Test fun unknownOrDifferentCampusDoesNotIssueFloorRequests() = runTest {
        for (name in listOf("未知校区", "雁塔")) {
            val result = query.readOnly(buildJsonObject { put("campus", name) }, LibraryCampus.XINGQING, reservation)
            assertNull(result.widget)
        }
        assertNull(query.readOnly(empty, null, reservation).widget)
        assertEquals(0, requests)
    }

    @Test fun noEastCampusFallbackInOtherLibraries() = runTest {
        val failed = LibraryAgentQuery({ error("unavailable") }, { emptyMap() }, mapOf("兴庆区域" to "a"), { error("unexpected") })
        val result = failed.readOnly(empty, LibraryCampus.YANTA, reservation)
        assertFalse("兴庆区域" in result.text)
        assertNull(result.widget)
    }

    @Test fun cancellationAndAccountChangeDoNotYieldPartialResults() = runTest {
        val cancelled = LibraryAgentQuery({ throw CancellationException() }, { emptyMap() }, emptyMap(), { error("unexpected") })
        assertFailsWith<CancellationException> { cancelled.readOnly(empty, LibraryCampus.YANTA, reservation) }
        var valid = true
        val swapped = LibraryAgentQuery({ valid = false; mapOf("a" to "北楼") }, { emptyMap() }, emptyMap(), { error("unexpected") })
        assertFailsWith<StaleSessionOperation> {
            withSessionGuard({ valid }) { swapped.readOnly(empty, LibraryCampus.YANTA, reservation) }
        }
    }
}
