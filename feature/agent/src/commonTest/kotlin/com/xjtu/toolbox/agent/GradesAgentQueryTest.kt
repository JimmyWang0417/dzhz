package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.score.ReportedGrade
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

class GradesAgentQueryTest {
    private val host = DemoScheduleHost()
    private val cache = host.cache(null)
    private val rows = listOf(ReportedGrade("高等数学", 4.0, "90", 4.0, "2025-2026-1"))
    private val term = rows.first().term
    private suspend fun offline(term: String?) = GradesAgentQuery.query(term, cache) { error("private") }

    @Test fun failureOnlyReplaysTheSameTermAndSaysWhen() = runTest {
        val live = GradesAgentQuery.query(term, cache) { rows }
        val stale = offline(term)
        assertContains(stale.text, "warning: live_fetch_failed; as_of: ")
        assertContains(stale.text, live.text)
        assertNull(stale.widget)
        // 没查过全部成绩，不能拿某一学期的来顶
        val all = offline(null)
        assertContains(all.text, "cache: none")
        assertFalse("private" in all.text)
    }

    @Test fun lateGradesOfAPreviousAccountAreNotSaved() = runTest {
        var current = true
        assertFailsWith<StaleSessionOperation> {
            GradesAgentQuery.query(term, cache, { current }) { current = false; rows }
        }
        assertContains(offline(term).text, "cache: none")
    }
}
