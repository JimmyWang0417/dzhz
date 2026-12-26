package com.xjtu.toolbox.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json

private const val JWXT = "https://jwxt.xjtu.edu.cn/jwapp"
private const val APP = "$JWXT/sys/kcbcx"
private const val INDEX = "$APP/*default/index.do"
private const val TERMS = "$APP/modules/bjkcb/xnxqcx.do"
private const val CURRENT_TERM = "$APP/modules/bjkcb/dqxnxq.do"
private const val DEPARTMENTS = "$JWXT/code/44e02e19-e31b-4916-91b2-0a04380cbd3a.do"
private const val COURSES = "$APP/modules/qxkcb/qxfbkccx.do"
private const val TERM = "2098-2099-2"
private const val ORDER = "+KKDWDM,+KCH,+KXH"

class SchoolCourseApiCoreTest {
    private data class Request(
        val url: String,
        val form: Map<String, String>?,
        val headers: Map<String, String>,
    )

    private class Fixture(body: suspend (Request) -> String) {
        val calls = mutableListOf<Request>()
        val transport = SchoolCourseRequest { url, form, headers ->
            val request = Request(url, form, headers)
            calls.add(request)
            body(request)
        }
    }

    @Test
    fun `预热一次并给每个 POST 保留必要请求头和表单`() = runBlocking {
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> "<html></html>"
                TERMS -> """{"datas":{"xnxqcx":{"rows":[{"DM":"B","MC":"合成学期"},{"DM":"A"}]}}}"""
                CURRENT_TERM -> """{"datas":{"dqxnxq":{"rows":[{"DM":"  $TERM  "}]}}}"""
                DEPARTMENTS -> """{"datas":{"code":{"rows":[{"id":"2","name":"B"},{"id":"1","name":"A"}]}}}"""
                else -> error(request.url)
            }
        }
        val source = AppSchoolCourseSourceCore(SchoolCourseApiCore(fixture.transport))
        assertEquals(listOf(TermOption("B", "合成学期"), TermOption("A", "A")), source.terms())
        assertEquals(TERM, source.currentTerm())
        assertEquals(listOf(DepartmentOption("1", "A"), DepartmentOption("2", "B")), source.departments())

        val xhr = mapOf(
            "Accept" to "application/json, text/javascript, */*; q=0.01",
            "X-Requested-With" to "XMLHttpRequest",
            "Referer" to INDEX,
        )
        assertEquals(
            listOf(
                Request(INDEX, null, mapOf("Accept" to "text/html")),
                Request(TERMS, mapOf("*order" to "-DM"), xhr),
                Request(CURRENT_TERM, emptyMap(), xhr),
                Request(DEPARTMENTS, emptyMap(), xhr),
            ),
            fixture.calls,
        )
    }

    @Test
    fun `空当前学期按校园日期推算并保留暑假回退`() = runBlocking {
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> ""
                CURRENT_TERM -> """{"datas":{"dqxnxq":{"rows":[]}}}"""
                else -> error(request.url)
            }
        }
        val cases = mapOf(
            "2098-01-31" to "2097-2098-1",
            "2098-02-01" to "2097-2098-2",
            "2098-07-01" to "2097-2098-2",
            "2098-08-31" to "2097-2098-2",
            "2098-09-01" to "2098-2099-1",
        )
        for ((date, expected) in cases) {
            val api = SchoolCourseApiCore(fixture.transport) { LocalDate.parse(date) }
            assertEquals(expected, api.getCurrentTerm(), date)
        }
    }

    @Test
    fun `失败的预热允许业务请求并在下次重试`() = runBlocking {
        var warmups = 0
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> {
                    check(++warmups > 1) { "合成预热失败" }
                    ""
                }
                TERMS -> "{}"
                else -> error(request.url)
            }
        }
        val api = SchoolCourseApiCore(fixture.transport)
        repeat(3) { assertEquals(emptyList(), api.getTermList()) }
        assertEquals(listOf(INDEX, TERMS, INDEX, TERMS, TERMS), fixture.calls.map { it.url })
    }

    @Test
    fun `并发查询等待同一次预热`() = runBlocking {
        val release = CompletableDeferred<Unit>()
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> {
                    release.await()
                    ""
                }
                TERMS, DEPARTMENTS -> "{}"
                else -> error(request.url)
            }
        }
        val api = SchoolCourseApiCore(fixture.transport)
        val terms = async { api.getTermList() }
        val departments = async { api.getDepartments() }
        yield()
        assertEquals(listOf(INDEX), fixture.calls.map { it.url })
        release.complete(Unit)
        assertEquals(emptyList(), terms.await())
        assertEquals(emptyList(), departments.await())
        assertEquals(listOf(INDEX, TERMS, DEPARTMENTS), fixture.calls.map { it.url })
    }

    @Test
    fun `预热取消时不再发业务请求`() = runBlocking {
        val fixture = Fixture { throw CancellationException("合成取消") }
        assertFailsWith<CancellationException> { SchoolCourseApiCore(fixture.transport).getTermList() }
        assertEquals(listOf(INDEX), fixture.calls.map { it.url })
    }

    @Test
    fun `筛选表达式与分页保持原口径且发送端收到未编码的值`() = runBlocking {
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> ""
                COURSES -> """{"datas":{"qxfbkccx":{"totalSize":"11","rows":[{"KCM":"合成课程","KCH":"T-01","XF":"2.5","KRL":12,"SFXGXK":"1"}]}}}"""
                else -> error(request.url)
            }
        }
        val source = AppSchoolCourseSourceCore(SchoolCourseApiCore(fixture.transport))
        val result = source.query(
            SchoolCourseQuery(
                termCode = TERM,
                courseName = "合成 + &",
                courseCode = "T-01",
                teacher = "合成教师",
                departmentCode = "D01",
                className = "合成班",
                campusCode = "01",
                isPublicElective = false,
                electiveCategoryCode = "07",
                weekday = 7,
                startSection = 3,
                endSection = 4,
            ),
            page = 3,
            pageSize = 5,
        )
        assertEquals(11, result.totalSize)
        assertEquals(3, result.pageNumber)
        assertEquals(5, result.pageSize)
        assertEquals(3, result.totalPages)
        val course = result.courses.single()
        assertEquals("合成课程", course.courseName)
        assertEquals("T-01", course.courseCode)
        assertEquals(2.5, course.credit)
        assertEquals(12, course.remaining)
        assertEquals(0, course.enrollCount)
        assertEquals(0.0, course.practiceHours)
        assertEquals("", course.scheduleLocation)
        assertEquals(true, course.isPublicElective)

        val form = requireNotNull(fixture.calls.last().form)
        assertEquals(
            mapOf("*order" to ORDER, "SKXQ" to "7", "KSJC" to "3", "JSJC" to "4", "pageSize" to "5", "pageNumber" to "3"),
            form - "querySetting",
        )
        val requiredConditions = """
            [{"name":"XNXQDM","value":"$TERM","linkOpt":"and","builder":"equal"},
              [{"name":"RWZTDM","value":"1","linkOpt":"and","builder":"equal"},
               {"name":"RWZTDM","linkOpt":"or","builder":"isNull"}]],
            {"name":"*order","value":"$ORDER","linkOpt":"AND","builder":"m_value_equal"}
        """.trimIndent()
        val expected = """
            [
              {"name":"KCM","caption":"课程名","linkOpt":"AND","builderList":"cbl_String","builder":"include","value":"合成 + &"},
              {"name":"KCH","caption":"课程号","linkOpt":"AND","builderList":"cbl_String","builder":"include","value":"T-01"},
              {"name":"SKJS","caption":"上课教师","linkOpt":"AND","builderList":"cbl_String","builder":"include","value":"合成教师"},
              {"name":"KKDWDM","caption":"开课单位","linkOpt":"AND","builderList":"cbl_String","builder":"equal","value":"D01"},
              {"name":"SKBJ","caption":"上课班级","linkOpt":"AND","builderList":"cbl_String","builder":"include","value":"合成班"},
              {"name":"XXXQDM","caption":"学校校区","linkOpt":"AND","builderList":"cbl_String","builder":"equal","value":"01"},
              {"name":"SFXGXK","caption":"是否校公选课","linkOpt":"AND","builderList":"cbl_String","builder":"equal","value":"0"},
              {"name":"XGXKLBDM","caption":"校公选课类别","linkOpt":"AND","builderList":"cbl_m_List","builder":"m_value_equal","value":"07"},
              $requiredConditions
            ]
        """.trimIndent()
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(form.getValue("querySetting")))

        val empty = source.query(
            SchoolCourseQuery(termCode = TERM, courseName = " ", weekday = -1, startSection = -2),
            page = 1,
            pageSize = 20,
        )
        assertEquals(1, empty.pageNumber)
        val emptyForm = requireNotNull(fixture.calls.last().form)
        assertEquals("", emptyForm["SKXQ"])
        assertEquals("", emptyForm["KSJC"])
        assertEquals("", emptyForm["JSJC"])
        assertEquals(
            Json.parseToJsonElement("[$requiredConditions]"),
            Json.parseToJsonElement(emptyForm.getValue("querySetting")),
        )
        assertNull(fixture.calls.first().form)
    }

    @Test
    fun `全校课程学分支持小数简写及正值 XF_DISPLAY 回退`() = runBlocking {
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> ""
                COURSES -> """{"datas":{"qxfbkccx":{"totalSize":2,"rows":[
                    {"KCM":"训练一","KCH":"T-DOT","XF":".5"},
                    {"KCM":"训练二","KCH":"T-DISP","XF":0,"XF_DISPLAY":"0.5"}
                ]}}}"""
                else -> error(request.url)
            }
        }
        val result = SchoolCourseApiCore(fixture.transport).queryCourses(termCode = TERM)
        assertEquals(listOf(0.5, 0.5), result.courses.map { it.credit })
    }

    @Test
    fun `courseCredits 同课程号优先取正学分并保留确认 0 学分课程`() = runBlocking {
        val fixture = Fixture { request ->
            when (request.url) {
                INDEX -> ""
                COURSES -> {
                    val query = request.form?.get("querySetting").orEmpty()
                    val page = request.form?.get("pageNumber")
                    when {
                        "\"T-POS\"" in query && page == "1" ->
                            """{"datas":{"qxfbkccx":{"totalSize":100,"rows":[
                                {"KCM":"训练","KCH":"T-POS","XF":0},
                                {"KCM":"训练","KCH":"T-POS"}
                            ]}}}"""
                        "\"T-POS\"" in query && page == "2" ->
                            """{"datas":{"qxfbkccx":{"totalSize":100,"rows":[
                                {"KCM":"训练","KCH":"T-POS","XF":"0.5"}
                            ]}}}"""
                        "\"T-ZERO\"" in query ->
                            """{"datas":{"qxfbkccx":{"totalSize":1,"rows":[
                                {"KCM":"目标教学","KCH":"T-ZERO","XF":0}
                            ]}}}"""
                        "\"T-INVALID\"" in query ->
                            """{"datas":{"qxfbkccx":{"totalSize":2,"rows":[
                                {"KCM":"异常一","KCH":"T-INVALID","XF":-1},
                                {"KCM":"异常二","KCH":"T-INVALID","XF":"NaN"}
                            ]}}}"""
                        "\"T-TRUNC\"" in query && page == "1" ->
                            """{"datas":{"qxfbkccx":{"totalSize":300,"rows":[
                                {"KCM":"截断零学分","KCH":"T-TRUNC","XF":0}
                            ]}}}"""
                        "\"T-TRUNC\"" in query ->
                            """{"datas":{"qxfbkccx":{"totalSize":300,"rows":[]}}}"""
                        else -> """{"datas":{"qxfbkccx":{"totalSize":0,"rows":[]}}}"""
                    }
                }
                else -> error(request.url)
            }
        }
        val core = JwxtScheduleCore(transport = { url, form, headers ->
            fixture.transport.request(url, form?.toMap(), headers)
        })
        val lookup = core.courseCredits(TERM, listOf("T-POS", "T-ZERO", "T-INVALID", "T-TRUNC", "T-MISS"))
        assertEquals(mapOf("T-POS" to 0.5, "T-ZERO" to 0.0), lookup.credits)
        assertEquals(setOf("T-MISS"), lookup.notFound)
    }
}
