package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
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

    @Test fun groupsAreScopedBeforeReadingVisibleNotices() {
        val data = json("""{"interactions":[
            {"course_id":8,"items":[{"type":"vote"}]},
            {"course_id":7,"items":[
                {"course_id":7,"type":"vote","id":"message","payload":{"id":42,"name":"选题","start_time":"09:15"}},
                {"course_id":7,"type":"feedback","hidden":true},
                {"course_id":9,"type":"classroom"},
                {"type":"race_answer"}
            ]}
        ]}""")
        assertEquals(listOf(LmsClassroomItem("选题", "09:15", action = LmsClassroomAction("vote", 42)), LmsClassroomItem("抢答")),
            parseClassroomItems(data, 7, global = true))
        val vote = json("""{"interactions":[{"type":"vote","data":{"topic":"主题"},"status":"finish"}]}""")
        assertEquals(LmsClassroomItem("主题", status = "已结束"), parseClassroomItems(vote, 7).single())
    }

    @Test fun numberRollcallLinkUsesTheActiveNoticePayloadOnly() {
        val notices = json("""{"interactions":[
            {"type":"number_rollcall","id":99,"payload":{"id":5},"course_id":7},
            {"type":"number_rollcall","id":98,"status":"finished","payload":{"id":4},"course_id":7}
        ]}""")
        assertEquals(listOf(LmsClassroomAction("number_rollcall", 5), null),
            parseClassroomItems(notices, 7, global = true).map { it.action })
        val history = json("""[{"type":"number_rollcall","id":3}]""")
        assertEquals(null, parseClassroomItems(history, 7).single().action)
    }

    @Test fun studentHistoryUsesPersonalStatusAndNeverOffersSubmission() {
        val history = json("""{"rollcalls":[
            {"rollcall_time":"09:00","source":"number","status":"on_call_fine"},
            {"status":"on_call_arrive_late_leave_early"},
            {"status":"on_sick_leave"},
            {"rollcall_id":2,"rollcall_status":"in_progress","is_number":true,"status":"absent"},
            {"rollcall_status":"finished","status":"absent"}
        ]}""")
        val items = parseClassroomItems(history, 7, rollcalls = true)
        assertEquals(listOf("已到", "迟到、早退", "请假", "待签到", "缺勤"), items.map { it.status })
        assertEquals("09:00", items.first().time)
        assertTrue(items.all { it.numberRollcall == null })
    }

    @Test fun emptyStudentRollcallsDoNotProbeTheRestrictedLegacyFlag() = runBlocking {
        val paths = mutableListOf<String>()
        val api = LmsClassroomApi({
            paths += it
            if (it.endsWith("is-ongoing")) error("403") else json("""{"rollcalls":[]}""")
        }, { 8 })
        assertTrue(api.currentRollcalls(7).isEmpty())
        assertEquals(listOf("api/course/7/student-onprogress-rollcalls"), paths)
    }

    @Test fun currentStudentRouteFallsBackToFlagWithoutInventingARollcall() = runBlocking {
        val paths = mutableListOf<String>()
        val api = LmsClassroomApi({
            paths += it
            if (it.endsWith("is-ongoing")) json("true") else error("旧版")
        }, { 8 }, { _, _ -> error("不应写入") })
        assertEquals(null, api.currentRollcalls(7).single().numberRollcall)
        assertEquals(listOf("api/course/7/student-onprogress-rollcalls", "api/course/7/rollcall/is-ongoing"), paths)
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
        assertTrue(api.currentRollcalls(7).isEmpty())
        assertTrue(api.rollcalls(7).isEmpty())
        assertTrue(api.ongoingInteractions(7).isEmpty())
        assertTrue(api.interactions(7).isEmpty())
        uid = null
        assertFailsWith<IllegalStateException> { api.rollcalls(7) }
        assertFailsWith<IllegalArgumentException> { api.interactions(0) }
        assertEquals(listOf(
            "api/course/7/student-onprogress-rollcalls",
            "api/course/7/student/42/rollcalls",
            "api/courses/interaction/on-going",
            "api/courses/7/interactions",
        ), paths)
    }
}
