package com.xjtu.toolbox.agent

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentNowTagTest {
    // 2026-12-07 是周一，冬季作息
    private fun at(h: Int, m: Int, day: Int = 7) = LocalDateTime(2026, 12, day, h, m)

    @Test fun firstMessageAlwaysTagged() {
        assertEquals("[现在：2026-12-07 08:10 周一 · 第13周 · 第1节 · m]", AgentNowTag.next(at(8, 10), 13, "m", null))
    }

    @Test fun shortGapSameStateSkips() {
        val prev = AgentNowTag.render(at(8, 10), 13, "m")
        assertNull(AgentNowTag.next(at(8, 20), 13, "m", prev))
    }

    @Test fun titleInThePreviousTagDoesNotForceANewOne() {
        // 历史里的标签带着对话标题（AgentViewModel 拼的那样）
        val prev = AgentNowTag.render(at(8, 10), 13, "m").removeSuffix("]") + AgentRetitle.tag("选课") + "]"
        assertNull(AgentNowTag.next(at(8, 20), 13, "m", prev))
    }

    @Test fun fifteenMinutesOrStateChangeTagsAgain() {
        val prev = AgentNowTag.render(at(8, 10), 13, "m")
        assertNotNull(AgentNowTag.next(at(8, 25), 13, "m", prev))
        assertNotNull(AgentNowTag.next(at(8, 12), 13, "other", prev))
        assertNotNull(AgentNowTag.next(at(8, 10, day = 8), 13, "m", prev))
    }

    @Test fun vacationAndWeekend() {
        assertEquals("[现在：2026-12-07 08:10 周一 · 不在教学周]", AgentNowTag.render(at(8, 10), 0, ""))
        assertEquals("[现在：2026-12-12 08:10 周六 · 第13周]", AgentNowTag.render(at(8, 10, day = 12), 13, ""))
        assertEquals("[现在：2026-12-07 08:10 周一]", AgentNowTag.render(at(8, 10), null, ""))
    }

    @Test fun readsLastTagFromHistory() {
        val history = listOf(
            buildJsonObject { put("role", "user"); put("content", "[现在：2026-12-07 08:10 周一]\n你好") },
            buildJsonObject { put("role", "assistant"); put("content", JsonPrimitive("hi")) },
            buildJsonObject { put("role", "user"); put("content", "没带标签的追问") },
        )
        assertEquals("[现在：2026-12-07 08:10 周一]", AgentNowTag.lastIn(history))
    }
}
