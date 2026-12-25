package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.faculty.FacultyMember
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class FacultyAgentQueryTest {
    private fun args(raw: String = """{"name":"测试"}""") = Json.parseToJsonElement(raw).jsonObject
    private val members = listOf(
        FacultyMember(1, "测试甲", clickTimes = 90),
        FacultyMember(2, "测试", collegeName = "甲学院", clickTimes = 10),
        FacultyMember(3, "测试", collegeName = "乙学院", clickTimes = 20,
            phone = "000", contact = "000", mobilePhone = "001", profile = "简介\n   示例",
            homepageUrl = "https://example.invalid/faculty", picUrl = "photo"),
    )

    @Test
    fun exactNamesBeforeSimilarNamesAndSortByPopularity() = runTest {
        val text = FacultyAgentQuery.query(args()) { request, count ->
            assertEquals("测试", request.name)
            assertEquals(60, count)
            members
        }
        assertTrue(text.startsWith("有 2 位同名老师：\n【测试】 乙学院"))
        assertTrue("【测试】 甲学院" in text && "测试甲" !in text)
        assertTrue("电话：000 / 001" in text && "简介：简介 示例" in text)
        assertTrue("主页：https://example.invalid/faculty" in text && "photo" !in text)
    }

    @Test
    fun collegeAndLimitMatchJvmEntry() = runTest {
        val request = args("""{"name":"测试","college":"甲学","limit":"1"}""")
        val text = FacultyAgentQuery.query(request) { _, _ -> members }
        assertEquals("【测试】 甲学院", text)
        assertEquals(text, FacultyAgentQuery.query(args("""{"name":"测试","college":"甲学","limit":1}""")) { _, _ -> members })
        val similar = FacultyAgentQuery.query(args("""{"name":"未匹配","college":"无学院","limit":90}""")) { _, _ -> List(12) { members.first() } }
        assertTrue(similar.startsWith("无同名，相近结果："))
        assertEquals(8, similar.lines().count { it.startsWith("【") })
    }

    @Test
    fun defaultCountAndArgumentParsingAreIndependentOfFailureFormatting() = runTest {
        val candidates = List(6) { FacultyMember(it.toLong(), "测试", clickTimes = it.toLong()) }
        val mobile = FacultyAgentQuery.query(args()) { _, _ -> candidates }
        val withDetails = FacultyAgentQuery.query(args(), failure = { it.message.orEmpty() }) { _, _ -> candidates }
        assertEquals(mobile, withDetails)
        assertEquals(3, mobile.lines().count { it.startsWith("【") })
        assertEquals("fixture", FacultyAgentQuery.query(args(), failure = { it.message.orEmpty() }) { _, _ ->
            error("fixture")
        })
    }

    @Test
    fun missingNameEmptyAndFailureAreDistinct() = runTest {
        assertEquals(ToolReply.missing("name"), FacultyAgentQuery.query(args("{}")) { _, _ -> error("must not fetch") })
        assertEquals(ToolReply.empty("name: 测试"), FacultyAgentQuery.query(args()) { _, _ -> emptyList() })
        assertEquals(ToolReply.failed("find_faculty", null),
            FacultyAgentQuery.query(args()) { _, _ -> error("internal request details") })
    }

    @Test
    fun cancellationAndSessionChangeDiscardResults() = runTest {
        assertFailsWith<CancellationException> {
            FacultyAgentQuery.query(args()) { _, _ -> throw CancellationException() }
        }
        var current = true
        assertFailsWith<StaleSessionOperation> {
            withSessionGuard({ current }) {
                FacultyAgentQuery.query(args()) { _, _ -> current = false; members }
            }
        }
    }
}
