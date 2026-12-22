package com.xjtu.toolbox.agent

import com.xjtu.toolbox.ss.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

class SsActivityAgentQueryTest {
    private val activity = SsActivity("a", "合成讲座", "学业", "学院", "2026-12-01", "",
        SsActivityStatus.UPCOMING, 10, "2", null)
    private val calls = mutableListOf<String>()
    private val query = SsActivityAgentQuery(
        search = { keyword, order -> calls += "$keyword/$order"; listOf(activity) },
        groupProof = { calls += "proof"; List(21) { activity.copy(id = "g$it") } },
        mine = { calls += "mine"; listOf(SsMyApply("b", "合成报名", "通过", "进行中", "")) },
        detail = { id ->
            calls += id
            SsActivityDetail(activity, "<p>合成正文</p>", "合成须知", "教室", true, SsApplyMode.ONE_CLICK,
                "", "", 30, false, true, true, false, signSpot = 34.12345 to 108.56789)
        },
    )

    @Test fun readEndpointsRetainSortLimitsAndPlainTextWithoutCoordinates() = runBlocking {
        assertContains(query.query("search", keyword = "讲座", order = "points"), "积分 2")
        assertContains(query.query("search", order = "hot"), "讲座类")
        assertContains(query.query("search"), "10 人参与")
        val group = query.query("group_proof")
        assertContains(group, "id g19")
        assertFalse("id g20" in group)
        assertContains(query.query("mine"), "审核 通过")
        val text = query.query("detail", id = " a ")
        assertContains(text, "已报名")
        assertContains(text, "正文：合成正文")
        assertFalse("<p>" in text || "34.12345" in text)
        assertEquals(listOf("讲座/POINTS", "/HOT", "/TIME", "proof", "mine", "a"), calls)
    }

    @Test fun noSourceIsInvokedForWritesOrMissingDetailId() = runBlocking {
        for (action in listOf("apply", "cancel", "sign", "unknown")) {
            assertContains(query.query(action, id = "a"), "bad_value")
        }
        assertEquals(ToolReply.missing("id"), query.query("detail", id = " "))
        assertTrue(calls.isEmpty())
    }
}
