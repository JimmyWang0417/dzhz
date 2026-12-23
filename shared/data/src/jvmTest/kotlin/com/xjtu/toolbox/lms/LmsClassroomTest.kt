package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LmsClassroomTest {
    private fun json(text: String) = AppJson.parseToJsonElement(text)

    @Test fun ongoingFlagIsNotGuessedOnFailure() {
        assertTrue(parseRollcallOngoing(json("""{"is_ongoing":true}""")))
        assertFalse(parseRollcallOngoing(json("false")))
        assertFailsWith<IllegalStateException> { parseRollcallOngoing(json("""{"error":403}""")) }
    }

    @Test fun readsOnlyMyStatusAndDisplayedFields() {
        val data = json("""{"rollcalls":[{"status":"present","rollcall":{"title":"点名","start_time":"08:00","other":"hidden"}}]}""")
        assertEquals(listOf(LmsClassroomItem("点名", "08:00", "已到")), parseClassroomItems(data, 7, rollcalls = true))
    }

    @Test fun globalInteractionsAreScopedToCourse() {
        val data = json("""[{"course_id":8,"name":"其他课"},{"course":{"id":7},"title":"讨论","status":"ongoing"}]""")
        assertEquals(listOf(LmsClassroomItem("讨论", status = "进行中")), parseClassroomItems(data, 7, global = true))
        assertFailsWith<IllegalStateException> {
            parseClassroomItems(json("""[{"title":"未知课程"}]"""), 7, global = true)
        }
    }

    @Test fun malformedResponseIsNotEmptyHistory() {
        assertTrue(parseClassroomItems(json("""{"interactions":[]}"""), 7).isEmpty())
        assertFailsWith<IllegalStateException> { parseClassroomItems(json("""{"error":"login"}"""), 7) }
        assertFailsWith<IllegalStateException> { parseClassroomItems(json("""[{"unknown":42}]"""), 7) }
    }
}
