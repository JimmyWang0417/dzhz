package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.util.safeParseJsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class ScoreApiCoreTest {

    @Test
    fun gradeUsesTermJsonAndPreservesNumericAndRankScores() = runBlocking {
        val termsRequested = mutableListOf<String>()
        val api = JwappApiCore { url, json, headers ->
            assertEquals("https://jwapp.xjtu.edu.cn/api/biz/v410/score/termScore", url)
            assertEquals(mapOf("Content-Type" to "application/json"), headers)
            termsRequested += checkNotNull(json.safeParseJsonObject()["termCode"]).jsonPrimitive.content
            """
                {"code":200,"data":{"termScoreList":[
                    {"termCode":"synthetic-term","termName":"样例学期","scoreList":[
                        {"id":"sample-a","termCode":"synthetic-term","courseName":"样例课程(0TEST12345)",
                         "score":"86.5","coursePoint":2,"passFlag":true},
                        {"id":"sample-b","courseName":"等级课程","score":"通过","gpa":null}
                    ]}
                ]}}
            """.trimIndent()
        }

        val term = api.getGrade().single()
        assertEquals("synthetic-term", term.termCode)
        assertEquals("样例学期", term.termName)
        val (numeric, rank) = term.scoreList
        assertEquals("0TEST12345", numeric.courseCode)
        assertEquals(86.5, numeric.scoreValue)
        assertEquals(2.0, numeric.coursePoint)
        assertTrue(numeric.passFlag)
        assertEquals("通过", rank.score)
        assertNull(rank.scoreValue)
        assertNull(rank.gpa)
        api.getGrade("explicit-term")
        assertEquals(listOf("synthetic-term" to "样例学期"), api.getTermList())
        assertEquals(listOf("*", "explicit-term", "*"), termsRequested)
    }

    @Test
    fun detailParsesWeightsAndPreservesMissingDetailErrors() = runBlocking {
        var response = """
            {"code":200,"data":{"courseName":"样例课程","score":"95","gpa":0,"itemList":[
                {"itemName":"样例分项 A","itemPercent":"30%","itemScore":"90.5"},
                {"itemName":"样例分项 B","itemPercent":70,"itemScore":"通过"}
            ]}}
        """.trimIndent()
        val api = JwappApiCore { url, json, headers ->
            assertEquals("https://jwapp.xjtu.edu.cn/api/biz/v410/score/scoreDetail", url)
            assertEquals("""{"id":"sample-a"}""", json)
            assertEquals(mapOf("Content-Type" to "application/json"), headers)
            response
        }

        val detail = api.getDetail("sample-a")
        assertEquals(95.0, detail.scoreValue)
        assertEquals(4.3, detail.gpa)
        assertEquals(
            listOf(
                ScoreDetailItem("样例分项 A", 0.3, "90.5", 90.5),
                ScoreDetailItem("样例分项 B", 0.7, "通过", null),
            ),
            detail.itemList,
        )

        for (body in listOf(
            """{"code":200,"msg":"","data":null}""",
            """{"code":401,"msg":"样例响应"}""",
            """{"code":404,"msg":"样例响应"}""",
            """{"code":500,"msg":"暂无分项"}""",
        )) {
            response = body
            assertFailsWith<NoScoreDetailException> { api.getDetail("sample-a") }
        }

        response = """{"code":500,"msg":"样例服务错误"}"""
        val failure = assertFailsWith<RuntimeException> { api.getDetail("sample-a") }
        assertEquals(RuntimeException::class, failure::class)
        assertEquals("样例服务错误", failure.message)
    }

    @Test
    fun currentTermUsesGetAndAcceptsBothResponseShapes() = runBlocking {
        var response = """{"code":200,"data":{"xnxqdm":"nested-term"}}"""
        val api = JwappApiCore { url, json, headers ->
            assertEquals("https://jwapp.xjtu.edu.cn/api/biz/v410/common/school/time", url)
            assertNull(json)
            assertTrue(headers.isEmpty())
            response
        }

        assertEquals("nested-term", api.getCurrentTerm())
        response = """{"code":"200","xnxqdm":"flat-term"}"""
        assertEquals("flat-term", api.getCurrentTerm())
    }

    @Test
    fun preciseScoresWarmUpAndPaginateWithTheValidScoreForm() = runBlocking {
        var warmups = 0
        val pages = mutableListOf<String>()
        val firstRow = """{"KCM":"样例课程","XNXQDM":"synthetic-term","ZCJ":"91.25","XFJD":4.1,"XF":2,
            "DJCJLXDM":"sample-rank","DJCJMC":"优","PSCJ":-999,"PSCJXS":"0","QMCJ":93,"QMCJXS":"70%",
            "KCH":"TEST12345","JXBID":"sample-group","SFJG":"1","CXCKDM_DISPLAY":"正常","KCLBDM_DISPLAY":"必修"}"""
        val finalRow = """{"KCM":"下一页样例","ZCJ":88.5,"SFJG":0,"DJCJMC":"","PSCJ":87}"""
        val api = CjcxApiCore { url, form, headers ->
            if (form == null) {
                assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/cjcx/*default/index.do", url)
                assertTrue(headers.isEmpty())
                warmups++
                ""
            } else {
                assertEquals(1, warmups)
                assertEquals("https://jwxt.xjtu.edu.cn/jwapp/sys/cjcx/modules/cjcx/xscjcx.do", url)
                assertEquals(
                    mapOf(
                        "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                        "X-Requested-With" to "XMLHttpRequest",
                    ),
                    headers,
                )
                assertEquals(setOf("querySetting", "pageSize", "pageNumber"), form.keys)
                assertEquals("100", form.getValue("pageSize"))
                val filter = Json.parseToJsonElement(form.getValue("querySetting")).jsonArray.single().jsonObject
                assertEquals("SFYX", filter.getValue("name").jsonPrimitive.content)
                assertEquals("m_value_equal", filter.getValue("builder").jsonPrimitive.content)
                assertEquals("1", filter.getValue("value").jsonPrimitive.content)

                val page = form.getValue("pageNumber")
                pages += page
                val rows = when (page) {
                    "1" -> List(100) { firstRow }.joinToString(",")
                    "2" -> finalRow
                    else -> error("unexpected page")
                }
                """{"code":"0","datas":{"xscjcx":{"totalSize":101,"rows":[$rows]}}}"""
            }
        }

        val scores = api.getAllScores()
        assertEquals(101, scores.size)
        assertEquals(
            CjcxScore(
                courseName = "样例课程",
                termCode = "synthetic-term",
                zcj = 91.25,
                xfjd = 4.1,
                xf = 2.0,
                djcjlxdm = "sample-rank",
                djcjmc = "优",
                pscj = null,
                pscjxs = null,
                qmcj = 93.0,
                qmcjxs = "70%",
                kch = "TEST12345",
                jxbid = "sample-group",
                passFlag = true,
                examProp = "正常",
                kclbdm = "必修",
            ),
            scores.first(),
        )
        assertEquals(88.5, scores.last().zcj)
        assertEquals(87.0, scores.last().pscj)
        assertNull(scores.last().djcjmc)
        assertFalse(scores.last().passFlag)
        assertEquals(listOf("1", "2"), pages)
        assertEquals(scores, api.getAllScores())
        assertEquals(listOf("1", "2", "1", "2"), pages)
    }

    @Test
    fun staleOrCancelledWarmupNeverSubmitsTheForm() = runBlocking {
        for (cause in listOf(kotlinx.coroutines.CancellationException(), com.xjtu.toolbox.auth.AccountSwitchedException(""))) {
            val api = CjcxApiCore { _, form, _ ->
                assertNull(form)
                throw cause
            }
            assertTrue(runCatching { api.getAllScores() }.exceptionOrNull() === cause)
        }
    }

    @Test
    fun preciseScoresDistinguishWarmupFailureFromBusinessFailure() = runBlocking {
        var warmups = 0
        var queries = 0
        val api = CjcxApiCore { _, form, _ ->
            if (form == null) {
                warmups++
                if (warmups == 1) error("synthetic warmup failure")
                return@CjcxApiCore ""
            }
            queries++
            """{"code":7}"""
        }

        assertFailsWith<IllegalStateException> { api.getAllScores() }
        assertEquals(0, queries)
        repeat(2) {
            val failure = assertFailsWith<RuntimeException> { api.getAllScores() }
            assertEquals("xscjcx.do 业务错误: 7", failure.message)
        }
        assertEquals(3, warmups)
        assertEquals(2, queries)
    }
}
