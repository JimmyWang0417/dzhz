package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.test.runTest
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
    @Test fun classroomUsesFixedReadPathsAndCurrentIdentity() = runTest {
        val paths = mutableListOf<String>()
        var uid: Int? = 42
        val api = LmsClassroomApi(get = { path ->
            paths += path
            if (path.endsWith("/is-ongoing")) json("true") else json("[]")
        }, userId = { uid })
        assertTrue(api.rollcallOngoing(7))
        assertTrue(api.rollcalls(7).isEmpty())
        assertTrue(api.ongoingInteractions(7).isEmpty())
        assertTrue(api.interactions(7).isEmpty())
        uid = null
        assertFailsWith<IllegalStateException> { api.rollcalls(7) }
        assertFailsWith<IllegalArgumentException> { api.interactions(0) }
        assertEquals(listOf(
            "api/course/7/rollcall/is-ongoing",
            "api/course/7/student/42/rollcalls",
            "api/courses/interaction/on-going",
            "api/courses/7/interactions",
        ), paths)
    }
}
