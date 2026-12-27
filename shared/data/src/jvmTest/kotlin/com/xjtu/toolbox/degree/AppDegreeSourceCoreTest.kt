package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.schedule.CourseItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

class AppDegreeSourceCoreTest {
    private data class Call(val path: String, val form: Map<String, String>?, val headers: Map<String, String>) {
        val endpoint get() = path.substringAfterLast('/')
    }

    private class Fixture(private val respond: (Call) -> String) {
        val calls = mutableListOf<Call>()
        val request = DegreeJwxtRequest { url, form, headers ->
            check(url.startsWith("$BASE/"))
            val call = Call(url.removePrefix("$BASE/"), form, headers)
            calls.add(call)
            respond(call)
        }
    }

    @Test
    fun homeRequiresGradesButTheDetailPageCanStillShowThePlan() = runTest {
        val fixture = Fixture { call ->
            when (call.endpoint) {
                "grpyfacx.do" -> PLAN
                "kzcx.do" -> rows("kzcx")
                "kzkccx.do" -> rows("kzkccx")
                "qxpyfacx.do" -> rows("qxpyfacx")
                "queryXyzhbx.do" -> """{"code":"0","data":{}}"""
                else -> warmup(call)
            }
        }
        val expired = AuthExpiredException("合成成绩")
        val source = AppDegreeSourceCore(fixture.request, grades = { throw expired })
        assertSame(expired, assertFailsWith<AuthExpiredException> { source.fetchHome() })
        assertEquals(listOf("currentUser.do", "index.do", "grpyfacx.do"), fixture.calls.map { it.endpoint })
        assertTrue(source.fetch().gradesMissing)
        val empty = AppDegreeSourceCore(fixture.request, grades = { emptyList() }).fetchHome()
        assertEquals(DegreeHomeData("合成主修", null, emptyList()), empty)
    }

    @Test
    fun homeDoesNotRelabelExpiredPlanAsAPermissionError() = runTest {
        val expired = AuthExpiredException("教务")
        val fixture = Fixture { call ->
            if (call.endpoint == "grpyfacx.do") throw expired else warmup(call)
        }
        val source = AppDegreeSourceCore(
            openJwxt = { fixture.request }, grades = { emptyList() }, currentCourses = { emptyList() },
            legacyPlanPermissionFailure = { it is AuthExpiredException }, traceFailure = { _, _ -> }, traceRoleChange = {},
        )
        assertSame(expired, assertFailsWith<AuthExpiredException> { source.fetchHome() })
        assertSame(expired, assertFailsWith<RuntimeException> { source.fetch() }.cause)
    }

    @Test
    fun `读取主修并切换学生身份且只读取既有报告`() = runTest {
        val fixture = Fixture { call ->
            when (call.endpoint) {
                "currentUser.do" -> """{"datas":{"userGroups":[{"roleName":"学生","roleId":"student-role","currentRole":false}]}}"""
                "changeAppRole.do", "index.do" -> ""
                "setJwCommonAppRole.do" -> """{"code":0}"""
                "grpyfacx.do" -> PLAN
                "kzcx.do" -> rows("kzcx")
                "kzkccx.do" -> rows("kzkccx")
                "qxpyfacx.do" -> rows("qxpyfacx", """{"KZZD1":"合成说明","FATS":"合成方案"}""")
                "queryXyzhbx.do" -> """{"code":"0","data":{"ready":true}}"""
                else -> error(call.endpoint)
            }
        }
        val source = AppDegreeSourceCore(fixture.request, grades = { error("合成成绩失败") })
        val raw = source.fetch()
        assertEquals("major-code", raw.planCode)
        assertEquals("合成说明\n合成方案", raw.notes)
        assertTrue(raw.gradesMissing)
        assertEquals("""{"ready":true}""", raw.report.toString())
        val planIndex = "sys/xsfacx/*default/index.do"
        val reportIndex = "sys/xywccx/*default/index.do"
        val xhr = mapOf("X-Requested-With" to "XMLHttpRequest")
        assertEquals(listOf("currentUser.do", "changeAppRole.do", "setJwCommonAppRole.do", "index.do",
            "grpyfacx.do", "kzcx.do", "kzkccx.do", "qxpyfacx.do",
            "currentUser.do", "changeAppRole.do", "setJwCommonAppRole.do", "index.do", "queryXyzhbx.do"),
            fixture.calls.map { it.endpoint })
        assertEquals(Call("sys/homeapp/api/home/currentUser.do", null, emptyMap()), fixture.calls[0])
        assertEquals(Call("sys/homeapp/api/home/changeAppRole.do", mapOf("appRole" to "student-role"), xhr), fixture.calls[1])
        assertEquals(Call("sys/jwpubapp/pub/setJwCommonAppRole.do", mapOf("ROLEID" to "student-role"),
            xhr + ("Referer" to "$BASE/$planIndex")), fixture.calls[2])
        assertEquals(Call(planIndex, null, emptyMap()), fixture.calls[3])
        assertEquals(emptyMap(), fixture.calls[4].form)
        assertEquals(mapOf("PYFADM" to "major-code"), fixture.calls[5].form)
        assertEquals(xhr + ("Referer" to "$BASE/$reportIndex"), fixture.calls.last().headers)
        val reportParam = Json.parseToJsonElement(fixture.calls.last().form!!.getValue("requestParamStr")).jsonObject
        assertEquals("\"synthetic-id\"", reportParam.getValue("XH").toString())
        assertEquals("\"合成姓名\"", reportParam.getValue("XM").toString())
        assertEquals("\"04\"", reportParam.getValue("SCLBDM").toString())
    }

    @Test
    fun `方案搜索保留查询条件且浏览别的方案不请求个人报告`() = runTest {
        val fixture = Fixture { call ->
            when (call.endpoint) {
                "currentUser.do" -> """{"datas":{"userGroups":[{"roleName":"学生","roleId":"student-role","currentRole":true}]}}"""
                "index.do" -> ""
                "setJwCommonAppRole.do" -> """{"code":0}"""
                "qxpyfacxzl.do" -> """{"code":0,"datas":{"qxpyfacxzl":{"totalSize":"41","rows":[{"PYFADM":"other","PYFAMC":"合成方案","NJDM":"2099"}]}}}"""
                "qxpyfacx.do" -> rows("qxpyfacx", """{"ZSYQXF":"120"}""")
                "kzcx.do" -> rows("kzcx")
                "kzkccx.do" -> rows("kzkccx")
                else -> error(call.endpoint)
            }
        }
        val source = AppDegreeSourceCore(fixture.request, grades = { emptyList() })
        val page = source.searchPlans("计算机 + 软件", "2099")
        assertEquals(41, page.total)
        val queried = fixture.calls.last()
        assertEquals("sys/qxfacx/modules/pyfacxepg/qxpyfacxzl.do", queried.path)
        val form = checkNotNull(queried.form)
        assertEquals("-NJDM,+DWDM,+ZYDM", form["*order"])
        assertEquals("40", form["pageSize"])
        assertEquals("1", form["pageNumber"])
        val conditions = Json.parseToJsonElement(form.getValue("querySetting")).jsonArray
        assertEquals("\"计算机 + 软件\"", conditions[0].jsonArray[0].jsonObject.getValue("value").toString())
        assertEquals(listOf("\"2099\"", "\"99\"", "\"01\""), conditions.drop(1).map { it.jsonObject.getValue("value").toString() })
        val raw = source.fetchPlan(page.plans.single())
        assertEquals("other", raw.planCode)
        assertEquals(120.0, raw.required)
        assertNull(raw.report)
        assertFalse(fixture.calls.any { it.endpoint in setOf("changeAppRole.do", "queryXyzhbx.do", "bysc.do") })
    }

    @Test
    fun `培养方案 403 提示学生权限且 401 保留登录失效`() = runTest {
        val expired = AuthExpiredException("教务")
        val cases = listOf<() -> String>(
            { throw com.xjtu.toolbox.auth.CampusHttpError(403) },
            { """{"code":403,"message":"合成上游错误"}""" },
        )
        for (reply in cases) {
            val fixture = Fixture { if (it.endpoint == "grpyfacx.do") reply() else warmup(it) }
            val error = assertFailsWith<RuntimeException> {
                AppDegreeSourceCore(fixture.request, grades = { emptyList() }).fetch()
            }
            assertTrue(error.message.orEmpty().contains("把身份切换成「学生」"))
            assertEquals("grpyfacx.do", fixture.calls.last().endpoint)
        }
        val fixture = Fixture { if (it.endpoint == "grpyfacx.do") throw expired else warmup(it) }
        assertSame(expired, assertFailsWith<AuthExpiredException> {
            AppDegreeSourceCore(fixture.request, grades = { emptyList() }).fetch()
        })
    }

    @Test
    fun `重算显式提交并按进度结束或超时`() = runTest {
        for (finished in listOf(true, false)) {
            var polls = 0
            val fixture = Fixture { call ->
                when (call.endpoint) {
                    "grpyfacx.do" -> PLAN
                    "bysc.do" -> if (finished) """{"code":0}""" else "{}"
                    "byscjd.do" -> rows("byscjd", """{"YWCS":${++polls},"ZS":${if (finished) 2 else 31}}""")
                    else -> warmup(call)
                }
            }
            val source = AppDegreeSourceCore(fixture.request, grades = { error("重算不读成绩") })
            assertEquals(finished, source.recalculate())
            assertEquals(if (finished) 2 else 30, polls)
            assertEquals(mapOf("PYFADM" to "major-code", "BYNJDM" to "-", "SCLBDM" to "04", "XH" to "synthetic-id"),
                fixture.calls.single { it.endpoint == "bysc.do" }.form)
            assertEquals(mapOf("ZXJDKEY" to "BYSC_synthetic-id"), fixture.calls.last().form)
        }
    }

    @Test
    fun `重算请求传输失败时不轮询旧结果`() = runTest {
        val rejected = IOException("服务返回 HTTP 403")
        val fixture = Fixture { call ->
            when (call.endpoint) {
                "grpyfacx.do" -> PLAN
                "bysc.do" -> throw rejected
                else -> warmup(call)
            }
        }
        val error = assertFailsWith<IOException> {
            AppDegreeSourceCore(fixture.request, grades = { emptyList() }).recalculate()
        }
        assertSame(rejected, error)
        assertEquals("bysc.do", fixture.calls.last().endpoint)
    }

    @Test
    fun `取消和切号终止预热且格式错误不包含上游正文`() = runTest {
        for (failure in listOf(CancellationException("合成取消"), AccountSwitchedException("教务"), AuthExpiredException("教务"))) {
            val fixture = Fixture { throw failure }
            val error = assertFailsWith<Exception> {
                AppDegreeSourceCore(fixture.request, grades = { emptyList() }).fetch()
            }
            assertSame(failure, error)
            assertEquals("currentUser.do", fixture.calls.single().endpoint)
        }
        val timeout = IOException("预热失败")
        val unavailable = Fixture { throw timeout }
        assertSame(timeout, assertFailsWith<IOException> {
            AppDegreeSourceCore(unavailable.request, grades = { emptyList() }).fetch()
        })
        assertEquals(listOf("currentUser.do", "index.do"), unavailable.calls.map { it.endpoint })
        val fixture = Fixture { if (it.endpoint == "grpyfacx.do") """{"XH":"synthetic-id",""" else warmup(it) }
        val error = assertFailsWith<RuntimeException> {
            AppDegreeSourceCore(fixture.request, grades = { emptyList() }).fetch()
        }
        assertEquals("数据格式错误，无法解析", error.message)
        assertNull(error.cause)
    }

    @Test
    fun `课表跳过空缺学期保留较新重复项且最多回看四学期`() = runTest {
        val calls = mutableListOf<String?>()
        val current = "2099-2100-3"
        val courses = collectDegreeCurrentCourses(currentTerm = {
            assertEquals(listOf<String?>(null), calls)
            current
        }) { term ->
            calls.add(term)
            when (term) {
                null -> emptyList()
                "2099-2100-2" -> listOf(CourseItem(courseCode = "C", courseName = "新记录"), CourseItem(courseName = "无编号"))
                "2099-2100-1" -> throw IOException("合成学期失败")
                "2098-2099-3" -> listOf(CourseItem(courseCode = "C", courseName = "旧记录"), CourseItem(courseName = "无编号"))
                else -> error("超出回看上限")
            }
        }
        assertEquals(listOf(null, "2099-2100-2", "2099-2100-1", "2098-2099-3"), calls)
        assertEquals(listOf(DegreeCurrentCourse("C", "新记录", "2099-2100-2"),
            DegreeCurrentCourse("", "无编号", "2099-2100-2")), courses)

        val emptyCalls = mutableListOf<String?>()
        assertTrue(collectDegreeCurrentCourses(currentTerm = { current }) { term ->
            emptyCalls.add(term)
            emptyList()
        }.isEmpty())
        assertEquals(calls, emptyCalls)
    }

    private companion object {
        const val BASE = "https://jwxt.xjtu.edu.cn/jwapp"
        val PLAN = rows("grpyfacx",
            """{"XDLXDM":"02","PYFADM":"minor-code"},{"XDLXDM":"01","PYFADM":"major-code","PYFAMC":"合成主修","XH":"synthetic-id","XM":"合成姓名"}""")

        fun rows(module: String, entries: String = "") = """{"code":0,"datas":{"$module":{"rows":[$entries]}}}"""

        fun warmup(call: Call): String = when (call.endpoint) {
            "currentUser.do" -> """{"datas":{"userGroups":[]}}"""
            "index.do" -> ""
            else -> error(call.endpoint)
        }
    }
}
