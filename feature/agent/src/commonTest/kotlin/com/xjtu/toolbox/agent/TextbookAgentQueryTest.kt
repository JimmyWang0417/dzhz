package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScheduleSource
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TextbookItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class TextbookAgentQueryTest {
    private val cache = DemoScheduleHost().cache(null)
    private val book = TextbookItem("高数", "Calculus", "甲", "出版社", "978123", "42", "二版")
    private val none = TextbookItem("空课", "无教材", isbn = "9780000000000")
    private var active = true
    private fun api(read: (String?) -> List<TextbookItem>) = object : JwxtScheduleSource by DemoScheduleSource() {
        override suspend fun currentTerm() = "server"
        override suspend fun textbooks(studentId: String, term: String?): List<TextbookItem> {
            assertEquals("fixture", studentId)
            return read(term)
        }
    }

    @Test fun firstQueryResolvesTermAndCachesBeforeFiltering() = runTest {
        cache.dropJson("schedule_current_term")
        val source = api {
            assertEquals("server", it)
            listOf(none, book)
        }
        val result = TextbookAgentQuery.load(" CALC ", null, cache, "fixture", { source }, { active })
        assertEquals("server教材信息（筛选：CALC），共1条：\n• 高数：《Calculus》（甲 · 出版社 · 二版 · ISBN 978123 · ¥42）", result)
        assertEquals(listOf(none, book), ScheduleCache.readTextbooks(cache, "server"))
    }

    @Test fun explicitTermWinsAndLiveEmptyOverwritesOldRecords() = runTest {
        ScheduleCache.writeCurrentTerm(cache, "new")
        ScheduleCache.writeTextbooks(cache, "old", listOf(book))
        val source = api { assertEquals("old", it); emptyList() }
        val result = TextbookAgentQuery.load(null, "old", cache, "fixture", { source }, { active })
        assertEquals(ToolReply.empty("textbooks; term: old"), result)
        assertEquals(emptyList(), ScheduleCache.readTextbooks(cache, "old"))
    }

    @Test fun cachedTermAndOfflineFallbackPreserveOrderAndLimit() = runTest {
        ScheduleCache.writeCurrentTerm(cache, "local")
        val source = api { assertEquals("local", it); listOf(none) + List(30) { book } }
        val live = TextbookAgentQuery.load(null, "", cache, "fixture", { source }, { active })
        assertTrue(live.endsWith("shown: 30/31"))
        assertFalse("空课" in live)
        val offline = TextbookAgentQuery.load(null, null, cache, "fixture", { fail("离线不请求") }, { active }, online = false)
        assertEquals("source: cache\n$live", offline)
        val failed = TextbookAgentQuery.load(null, null, cache, "fixture", { error("private") }, { active })
        assertEquals(offline, failed)
    }

    @Test fun cancellationAndExpiredSessionNeverUseCache() = runTest {
        ScheduleCache.writeTextbooks(cache, "old", listOf(book))
        assertFailsWith<CancellationException> {
            TextbookAgentQuery.load(null, "old", cache, "fixture", { throw CancellationException() }, { active })
        }
        assertFailsWith<Expired> {
            TextbookAgentQuery.load(null, "old", cache, "fixture", { throw Expired() }, { active })
        }
        val failed = TextbookAgentQuery.load(null, "other", cache, "fixture", { error("private") }, { active })
        assertTrue(failed.startsWith("error: failed; action: get_textbooks"), failed)
        assertFalse("private" in failed)
    }

    @Test fun switchedAccountRejectsLateWrite() = runTest {
        ScheduleCache.writeTextbooks(cache, "old", listOf(book))
        val source = api { active = false; listOf(none) }
        assertFailsWith<StaleSessionOperation> {
            TextbookAgentQuery.load(null, "old", cache, "fixture", { source }, { active })
        }
        assertEquals(listOf(book), ScheduleCache.readTextbooks(cache, "old"))
    }

    private class Expired : Exception(), SessionExpiredFailure
}
