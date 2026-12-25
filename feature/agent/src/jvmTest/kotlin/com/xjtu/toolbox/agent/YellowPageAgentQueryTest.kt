package com.xjtu.toolbox.agent

import com.xjtu.toolbox.yellowpage.YellowPageCategory
import com.xjtu.toolbox.yellowpage.YellowPageData
import com.xjtu.toolbox.yellowpage.YellowPageDepartment
import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class YellowPageAgentQueryTest {
    private val source = object : YellowPageSource {
        override suspend fun getData(forceRefresh: Boolean): YellowPageData {
            assertFalse(forceRefresh)
            return YellowPageData(
                categories = listOf(YellowPageCategory(1, "教务服务"), YellowPageCategory(2, "后勤服务")),
                departments = (1..24).map {
                    YellowPageDepartment(it, if (it == 1) 1 else 2, "Office-$it", "000-$it")
                },
                updateTime = "2026-01-02",
            )
        }
    }

    private suspend fun query(args: String) = yellowPageAgentQuery(source, Json.parseToJsonElement(args).jsonObject)

    @Test
    fun categoryAndKeywordUseTheSameDirectoryAsThePage() = runTest {
        assertEquals("校园黄页（更新于2026-01-02）：\nOffice-1｜000-1｜教务服务",
            query("""{"category":"教务","query":" office "}"""))
        assertEquals("校园黄页（更新于2026-01-02）：\nOffice-21｜000-21｜后勤服务",
            query("""{"query":"000-21"}"""))
        assertEquals(ToolReply.empty("yellow_page"), query("""{"query":"000-21","category":"教务"}"""))
        assertEquals(ToolReply.notFound("category", "未知", listOf("教务服务", "后勤服务")),
            query("""{"category":"未知"}"""))
    }

    @Test
    fun limitMatchesOriginalDefaultAndBounds() = runTest {
        for ((args, expected) in listOf("{}" to 10, """{"limit":"0"}""" to 1, """{"limit":30}""" to 20)) {
            val text = query(args)
            assertEquals(expected, text.lines().count { it.startsWith("Office-") })
            assertEquals("（已按 limit 截断）", text.lines().last())
        }
    }

    @Test
    fun cancelledFetchDoesNotProduceAToolResult() = runTest {
        val cancelled = object : YellowPageSource {
            override suspend fun getData(forceRefresh: Boolean): YellowPageData = throw CancellationException()
        }
        assertFailsWith<CancellationException> {
            yellowPageAgentQuery(cancelled, Json.parseToJsonElement("{}").jsonObject)
        }
    }
}
