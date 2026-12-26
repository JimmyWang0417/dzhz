package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.attendance.TermInfo
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.JwxtLogin
import com.xjtu.toolbox.auth.MFAContext
import com.xjtu.toolbox.auth.MfaCoordinator
import com.xjtu.toolbox.auth.MfaRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** PR #1202 评审问题回归测试。 */
class JwxtReviewRegressionTest {

    @Test
    fun `scheduleRows 遇到有上课周但缺星期或节次的行时仅跳过该行`() {
        val root = Json.parseToJsonElement(
            """
            {
              "datas": {
                "xskcb": {
                  "rows": [
                    {"KCH":"BAD01","KCM":"残缺课程","SKZC":"11100","SKXQ":"","KSJC":"1","JSJC":"2"},
                    {"KCH":"OK01","KCM":"正常课程","SKZC":"11100","SKXQ":"2","KSJC":"3","JSJC":"4"}
                  ]
                }
              }
            }
            """.trimIndent(),
        ).jsonObject
        val rows = JwxtScheduleParser.scheduleRows(root)
        assertEquals(listOf("OK01"), rows.map { it.course.courseCode })
    }

    @Test
    fun `examSchedule 在 datas 缺少 wdksap 时返回空列表`() = runTest {
        val core = JwxtScheduleCore { url, _, _ ->
            assertEquals(JwxtEndpoint.EXAMS.url, url)
            """{"datas":{}}"""
        }
        assertEquals(emptyList(), core.examSchedule("2025-2026-2"))
    }

    @Test
    fun `按日期推出来的当前学期不算教务确认过`() = runTest {
        var rows = "[]"
        val core = JwxtScheduleCore { _, _, _ -> """{"datas":{"dqxnxq":{"rows":$rows}}}""" }
        assertFalse(core.isConfirmedTerm(core.currentTerm()))
        rows = """[{"DM":"2025-2026-2","MC":"第二学期"}]"""
        assertEquals("2025-2026-2", core.currentTerm())
        assertTrue(core.isConfirmedTerm("2025-2026-2"))
        assertFalse(core.isConfirmedTerm("2025-2026-1"))
    }

    @Test
    fun `一直开着跨了学期，隔天会重新问当前学期`() = runTest {
        var day = LocalDate(2026, 8, 30)
        var term = "2025-2026-2"
        var asked = 0
        val core = JwxtScheduleCore(today = { day }) { _, _, _ ->
            asked++
            """{"datas":{"dqxnxq":{"rows":[{"DM":"$term","MC":"学期"}]}}}"""
        }
        assertEquals("2025-2026-2", core.currentTerm())
        term = "2026-2027-1"
        assertEquals("2025-2026-2", core.currentTerm())
        assertEquals(1, asked, "同一天只问一次")
        day = LocalDate(2026, 8, 31)
        assertFalse(core.isConfirmedTerm("2025-2026-2"), "隔天没重新问到之前不算确认过")
        assertEquals("2026-2027-1", core.currentTerm())
    }

    @Test
    fun `教材分页内容包含 login 书名与拉丁扩展实体时可正常解析`() = runTest {
        var calls = 0
        val report = JwxtTextbookReport { _, _, _ ->
            calls++
            if (calls == 1) {
                "<script>FR.SessionMgr.register('123456', {});</script>"
            } else {
                """
                <table>
                  <tr><td>课程名<td>书名<td>作者</tr>
                  <tr><td>数学<td>login guide<td>Poincar&eacute;</tr>
                </table>
                """.trimIndent()
            }
        }
        val items = report.load("2211223344", "2025-2026-2")
        assertEquals(1, items.size)
        assertEquals("数学", items[0].courseName)
        assertEquals("login guide", items[0].textbookName)
        assertEquals("Poincaré", items[0].author)
    }

    @Test
    fun `JwxtLogin postLogin 在中间跳返回 500 时仍会带会话重试教务入口`() {
        var retried = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            retried = true
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("ok".toResponseBody("text/html".toMediaType()))
                .build()
        }.build()
        val failedHop = Response.Builder()
            .request(okhttp3.Request.Builder().url("https://login.xjtu.edu.cn/cas/login").build())
            .protocol(Protocol.HTTP_1_1)
            .code(500)
            .message("Error")
            .body("boom".toResponseBody("text/html".toMediaType()))
            .build()
        val login = JwxtLogin(session = client, allowExistingSession = false)
        login.postLogin(failedHop)
        assertTrue(retried)
    }

    @Test
    fun `MfaCoordinator 在宿主短暂归零时不会取消进行中的验证`() = runTest {
        var verified = false
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            verified = true
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"code":0,"data":{"status":"2"}}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val login = JwxtLogin(session = client, allowExistingSession = false)
        val ctx = MFAContext(login, state = "st").apply { gid = "g1" }
        val coordinator = MfaCoordinator()
        val detach = coordinator.attachMfaHost()
        val job = async {
            coordinator.verifyMfaWithUser(siteKey = "jwxt", siteName = "教务", ctx = ctx)
        }
        while (coordinator.activeMfaRequest.value == null) delay(5)
        detach()
        val req = coordinator.activeMfaRequest.value
        assertTrue(req is MfaRequest)
        req.submit("123456")
        assertTrue(job.await())
        assertTrue(verified)
    }

    @Test
    fun `CourseLinkCache 在刷新途中关闭存储时回写阶段不会落盘分片`() = runTest {
        val accountId = "review_cache_test_${System.nanoTime()}"
        val term = "2025-2026-2"
        var enabled = true
        val cache = CourseLinkCache(accountId, current = { true })
        val api = object : AttendanceSource {
            override suspend fun getStudentInfo(): Map<String, Any> = emptyMap()
            override suspend fun getTermList(): List<TermInfo> =
                listOf(TermInfo(bh = "1", name = "2025-2026 第二学期", startDate = "2026-02-23", endDate = "2026-07-05", code = term))
            override suspend fun getTermBh(): String = "1"
            override suspend fun getWaterRecords(termBh: String?, startDate: String, endDate: String): List<AttendanceWaterRecord> {
                enabled = false
                return emptyList()
            }
            override suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat> = emptyList()
            override suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat> = emptyList()
            override suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> = emptyList()
            override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> = emptyList()
        }
        cache.attendance(postgraduate = false, term = term, sealedTerm = false, storageEnabled = { enabled }) { api }
        assertFalse(AttendanceRecordStore.load(false, term, accountId) != null)
    }
}
