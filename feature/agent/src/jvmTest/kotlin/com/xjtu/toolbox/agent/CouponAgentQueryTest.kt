package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponPage
import com.xjtu.toolbox.coupon.CouponRecord
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class CouponAgentQueryTest {
    private class Cache : ScheduleCacheStore {
        var saved: String? = null
        override fun readJson(key: String, ttlMs: Long) = saved
        override fun writeJson(key: String, json: String) { saved = json }
        override fun readJsonStale(key: String) = saved
        override fun dropJson(key: String) { saved = null }
        override fun ageMsOfJson(key: String): Long? = null
    }
    private class Expired : Exception(), SessionExpiredFailure
    private val page = CouponPage(listOf(CouponRecord(
        "secret-send", "secret-card", "午餐", "学生券", 501L, 90L, 1, "今天", "明天", "secret-url"
    )), 1)

    @Test
    fun defaultReadsOnlyTwoFirstPagesWithoutIdentifiers() = runTest {
        val seen = mutableListOf<CouponFilter>()
        val cache = Cache()
        val result = CouponAgentQuery.read(null, cache, { filter, index, size ->
            seen += filter
            assertEquals(1, index)
            assertEquals(20, size)
            page
        })
        assertEquals(listOf(CouponFilter.AVAILABLE, CouponFilter.USABLE), seen)
        assertEquals("可领取加餐券（1张）：\n午餐｜面额 ¥5.01｜今天~明天\n\n" +
            "可使用加餐券（1张）：\n午餐｜学生券｜余额 ¥0.90｜今天~明天\n", result)
        assertFalse("secret" in cache.saved.orEmpty())
    }

    @Test
    fun unsupportedStatusCannotOpenSessionOrReadAllCoupons() = runTest {
        val cache = Cache()
        CouponAgentQuery.read("all", cache, { _, _, _ -> page })
        val snapshot = cache.saved
        var calls = 0
        val queries = AcademicQueries(
            schedule = { _, _ -> error("unexpected") }, grades = { error("unexpected") },
            coupons = { status -> calls++; status ?: "default" },
        )
        val tools = ReviewedAcademicTools(queries, { true }) { false }
        val expected = ToolReply.badValue("status", "all/available/usable")
        for (bad in listOf("\"expired\"", "\"已用完\"", "\" \"", "[]", "{}", "false", "0")) {
            assertEquals(expected, tools.execute("get_coupons", """{"status":$bad}"""))
        }
        val invalid = CouponAgentQuery.read("expired", cache, { _, _, _ -> calls++; error("offline") })
        assertEquals(expected, invalid)
        assertEquals(0, calls)
        assertEquals(snapshot, cache.saved)
        assertEquals("default", tools.execute("get_coupons", "{}"))
        assertEquals("可领取", tools.execute("get_coupons", """{"status":"可领取"}"""))
        assertEquals(2, calls)
    }

    @Test
    fun staleIsScopedAndAnEmptyPageSupersedesPreviousResults() = runTest {
        val cache = Cache().apply { saved = "legacy" }
        suspend fun offline(status: String) =
            CouponAgentQuery.read(status, cache, { _, _, _ -> error("secret-url") })
        assertFalse("legacy" in offline("usable"))
        CouponAgentQuery.read(" 可使用 ", cache, { _, _, _ -> page })
        assertTrue("午餐" in offline("USABLE"))
        assertFalse("secret" in offline("USABLE"))
        assertFalse("午餐" in offline("unclaimed"))
        assertEquals(ToolReply.empty("coupons"),
            CouponAgentQuery.read("可用", cache, { _, _, _ -> CouponPage(emptyList(), 0) }))
        assertFalse("午餐" in offline("usable"))
    }

    @Test
    fun switchDuringFirstFetchStopsSecondFetchAndCaching() = runTest {
        val cache = Cache()
        var calls = 0
        assertFailsWith<StaleSessionOperation> {
            CouponAgentQuery.read(null, cache, { _, _, _ -> calls++; page }, { calls == 0 })
        }
        assertEquals(1, calls)
        assertNull(cache.saved)
    }

    @Test
    fun cancellationAndExpiredSessionNeverReturnSnapshots() = runTest {
        val cache = Cache()
        CouponAgentQuery.read(null, cache, { _, _, _ -> page })
        assertFailsWith<CancellationException> {
            CouponAgentQuery.read(null, cache, { _, _, _ -> throw CancellationException() })
        }
        assertFailsWith<Expired> {
            CouponAgentQuery.read(null, cache, { _, _, _ -> throw Expired() })
        }
    }
}
