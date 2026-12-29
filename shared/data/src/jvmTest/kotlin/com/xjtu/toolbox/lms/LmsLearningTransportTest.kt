package com.xjtu.toolbox.lms

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.KeyValueStore
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody

/** 本地截获实际取数请求。回包为合成样例，不使用学校账号。 */
class LmsLearningTransportTest {
    @Test fun selectedCourseAndStudentAreUsedAndAllOperationsAreReadOnly() = runBlocking<Unit> {
        val replies = mutableMapOf(
            "/user/index" to "<html></html>",
            "/api/profile" to """{"id":72}""",
            "/api/course/12/student/72/rollcalls" to """[{"status":"present"}]""",
            "/api/course/12/student-onprogress-rollcalls" to """{"rollcalls":[]}""",
            "/api/courses/interaction/on-going" to """[{"course_id":13,"title":"其他课程"}]""",
            "/api/interaction-activities/42/submission" to """{"status":"finished","score":5}""",
            "/api/courses/12/classroom-list" to """{"classrooms":[{"course_id":12,"id":8,"title":"检测"}]}""",
            "/api/classroom-exams/8" to """{"course_id":12,"id":8,"title":"检测","status":"finish"}""",
            "/api/classroom/8/result" to """{"examinee_id":72,"score":0}""",
            "/api/courses/12/interactions" to """[{"title":"投票"}]""",
            "/api/stat/students/72/courses/12" to """{"student_count":50}""",
            "/api/course/12/my-completeness" to "0.8",
            "/api/user/recently-visited-courses" to """[{"id":12,"name":"数学"}]""",
            "/api/courseware-quiz/activity/8/quizzes" to """[{"id":7}]""",
            "/api/courseware-quiz/quiz/7/my-submission" to """{"score":0}""",
            "/api/courseware-quiz/online-video/8/quizzes" to "[]",
            "/api/courseware-quiz/online-video/quiz/7/my-submission" to "null",
            "/api/online-videos/8/unplayed-segments" to "[[10,60]]",
            "/api/air-credit/user/courses/ai-ability" to """{"12":["airChatbot"]}""",
            "/api/air-agent/courses/12/persona" to """{"name":"课程助手"}""",
            "/api/course/12/knowledge-nodes" to """[{"id":2,"title":"导数"}]""",
            "/api/knowledge-node/2" to """{"description":"导数定义"}""",
            "/api/courses/12/correction-books" to """[{"id":3,"notebook_id":5}]""",
            "/api/correction-books/3/subject" to """{"stem":"问题"}""",
            "/api/notebooks/5" to """{"name":"练习"}""",
        )
        val source = sourceWithReplies(replies)
        assertEquals("已到", source.classroom.rollcalls(12).single().status)
        assertTrue(source.classroom.currentRollcalls(12).isEmpty())
        assertTrue(source.classroom.ongoingInteractions(12).isEmpty())
        assertEquals("投票", source.classroom.interactions(12).single().title)
        assertEquals(LmsClassroomAction("classroom", 8), source.classroom.classroomQuizzes(12).single().action)
        assertEquals("已结束", source.classroom.classroomQuizDetail(12, 8).status)
        assertEquals(0.0, source.classroom.classroomQuizResult(12, 8)?.score)
        assertEquals(5.0, source.classroom.interactionSubmission(42)?.score)
        assertEquals(50, source.studyStats.studentStats(12).studentCount)
        assertEquals("0.8", source.studyStats.myCompleteness(12))
        assertEquals(12, source.recentCourses().single().id)
        assertEquals(7, source.coursewareQuizzes(8).single().id)
        assertEquals(0.0, source.quizSubmission(7)?.score)
        assertTrue(source.coursewareQuizzes(8, true).isEmpty())
        assertNull(source.quizSubmission(7, true))
        assertEquals(60, source.unplayedSegments(8).single().endSeconds)
        with(source.courseTools) {
            assertEquals(listOf("AI 对话"), aiCapabilities(12))
            assertEquals("课程助手", assistant(12))
            assertEquals("导数定义", nodeDetail(nodes(12).single().id))
            val item = corrections(12).single()
            assertEquals("问题", subject(item.id))
            assertEquals("练习", notebook(item.notebookId!!))
        }
        assertTrue(replies.isEmpty(), replies.keys.toString())
    }

    @Test fun classroomAndStatsCanRetryAfterUnresolvedProfile() = runBlocking<Unit> {
        for (classroomFirst in listOf(true, false)) {
            val replies = mutableMapOf("/user/index" to "<html></html>", "/api/profile" to """{"id":0}""")
            val source = sourceWithReplies(replies)
            assertFailsWith<IllegalStateException> {
                if (classroomFirst) source.classroom.rollcalls(12) else source.studyStats.studentStats(12)
            }
            assertTrue(replies.isEmpty())
            replies["/user/index"] = "<html></html>"
            replies["/api/profile"] = """{"id":72}"""
            replies["/api/course/12/student/72/rollcalls"] = """[{"status":"present"}]"""
            replies["/api/stat/students/72/courses/12"] = """{"student_count":50}"""
            suspend fun classroom() = assertEquals("已到", source.classroom.rollcalls(12).single().status)
            suspend fun stats() = assertEquals(50, source.studyStats.studentStats(12).studentCount)
            if (classroomFirst) {
                classroom()
                stats()
            } else {
                stats()
                classroom()
            }
            assertTrue(replies.isEmpty())
        }
    }

    @Test fun switchingAccountsDropsCachedProfileAndStopsAnOldWrite() = runBlocking<Unit> {
        val replies = mutableMapOf(
            "/user/index" to "<html></html>",
            "/api/profile" to """{"id":72}""",
            "/api/course/12/student/72/rollcalls" to "[]",
        )
        val source = sourceWithReplies(replies)
        source.classroom.rollcalls(12)
        val stale = LmsApi(testSite { fail("切号后不应发送旧请求") })
        val epoch = AccountContext.switchEpoch
        try {
            AccountContext.advanceSwitchEpoch()
            assertFailsWith<AccountSwitchedException> { stale.putRollcallAnswer(31, "{}") }
            replies["/user/index"] = "<html></html>"
            replies["/api/profile"] = """{"id":73}"""
            replies["/api/course/12/student/73/rollcalls"] = "[]"
            source.classroom.rollcalls(12)
            assertTrue(replies.isEmpty())
        } finally {
            AccountContext.switchEpoch = epoch
        }
    }

    @Test fun numberAnswerUsesOneShotPutAndDoesNotFollowRedirects() = runBlocking {
        var sent = 0
        val api = LmsApi(testSite { chain ->
            val request = chain.request()
            sent++
            assertEquals("PUT", request.method)
            assertEquals("${LmsLogin.BASE_URL}/api/rollcall/31/answer_number_rollcall", request.url.toString())
            val body = assertNotNull(request.body)
            assertTrue(body.isOneShot())
            assertEquals("application/json", body.contentType().toString().substringBefore(';'))
            val json = okio.Buffer().also(body::writeTo).readUtf8()
            assertEquals("""{"numberCode":"0123","deviceId":"fixture"}""", json)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(307).message("Redirect")
                .header("Location", "${LmsLogin.BASE_URL}/user/index").body("".toResponseBody()).build()
        })
        val result = sendRollcallAnswer(31, "0123", "fixture", api::putRollcallAnswer)
        assertEquals(LmsRollcallResult.UNKNOWN, result)
        assertEquals(1, sent)
    }

    private fun sourceWithReplies(replies: MutableMap<String, String>) = AppLmsSource(testSite { chain ->
        val request = chain.request()
        assertEquals("GET", request.method)
        assertEquals(LmsLogin.BASE_URL + request.url.encodedPath, request.url.toString())
        val body = replies.remove(request.url.encodedPath) ?: fail("重复或意外请求 ${request.url}")
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .header("Content-Type", "application/json").body(body.toResponseBody()).build()
    })

    private fun testSite(interceptor: Interceptor): SiteSession {
        FakeCampusProxy.installFakeUpstreams()
        val site = object : SiteSession("lms-test", "思源", mustUseWebVpn = false) {
            override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
        }
        site.bind(SessionBackend(
            AccessMode.NORMAL, PersistentCookieJar("lms-test-${UUID.randomUUID()}"),
            SiteSnapshots(MemoryStore()), webVpnInterceptor = interceptor,
        ))
        return site
    }

    private class MemoryStore : KeyValueStore {
        override fun getString(key: String): String? = null
        override fun putString(key: String, value: String?) {}
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) {}
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) {}
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) {}
        override fun remove(key: String) {}
        override fun contains(key: String) = false
        override fun clear() {}
    }
}
