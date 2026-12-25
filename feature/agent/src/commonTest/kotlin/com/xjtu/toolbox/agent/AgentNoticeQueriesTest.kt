package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.notification.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.test.*

class AgentNoticeQueriesTest {
    private val cache = DemoScheduleHost().cache(null)
    private val item = Notification("示例", "https://example.invalid", NotificationSource.JWC,
        "第一行\n第二行", date = LocalDate(2026, 1, 1))
    private val partial = MergedNotificationPage(listOf(item), setOf(NotificationSource.OA), false)
    private fun queries(
        latest: suspend (List<NotificationSource>, Long) -> MergedNotificationPage = { _, _ -> error("unexpected") },
        search: suspend (List<NotificationSource>, String) -> MergedNotificationPage = { _, _ -> error("unexpected") },
    ) = AgentNoticeQueries(cache, { listOf(NotificationSource.JWC, NotificationSource.OA) }, latest, search)

    @Test fun selectSchoolSources() {
        assertEquals(listOf(NotificationSource.GS, NotificationSource.OA),
            AgentNoticeQueries.profileSources(AccountType.POSTGRADUATE, null))
        assertEquals(listOf(NotificationSource.JWC, NotificationSource.XSC, NotificationSource.PEC, NotificationSource.OA),
            AgentNoticeQueries.profileSources(AccountType.UNDERGRADUATE, null))
    }

    @Test fun slowSitesAreIdentifiedAndSummaryIsCached() = runTest {
        val result = queries(latest = { sites, timeout ->
            assertEquals(6000L, timeout)
            assertEquals(2, sites.size)
            partial
        }).query(buildJsonObject {})
        assertContains(result.text, "这次没取到：" + NotificationSource.OA.displayName)
        assertContains(result.text, "第一行 第二行")
        assertIs<NoticeWidget>(result.widget)
        assertEquals(result.text, Json.parseToJsonElement(cache.readJsonStale("agent_notifications")!!).jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test fun partialSearchIsNotAnEmptyAnswer() = runTest {
        val result = queries(search = { _, keyword ->
            assertEquals("关键词", keyword)
            partial.copy(items = emptyList())
        }).query(buildJsonObject { put("keyword", " 关键词 ") })
        assertContains(result.text, "不能认定全站没有结果")
        assertNull(result.widget)
    }

    @Test fun onlyTheSameListMayUseCacheWhenAllSitesFail() = runTest {
        val empty = buildJsonObject {}
        queries(latest = { _, _ -> partial }).query(empty)
        val offline = queries(latest = { sites, _ -> MergedNotificationPage(emptyList(), sites.toSet(), false) })
        val cached = offline.query(empty)
        assertContains(cached.text, "live_fetch_failed")
        assertContains(cached.text, "示例")
        assertNull(cached.widget)
        for (other in listOf(
            buildJsonObject { put("limit", 1) },
            buildJsonObject { put("source", NotificationSource.JWC.displayName) },
            buildJsonObject { put("keyword", "未搜索到") },
        )) {
            assertFalse("示例" in offline.query(other).text)
        }
        cache.writeJson("agent_notifications", "旧版示例")
        assertFalse("示例" in offline.query(empty).text)
    }

    @Test fun switchedAccountNeverPublishesOrCaches() = runTest {
        var active = true
        val source = queries(latest = { _, _ -> active = false; partial })
        assertFailsWith<StaleSessionOperation> {
            withSessionGuard({ active }) { source.query(buildJsonObject {}) }
        }
        assertNull(cache.readJsonStale("agent_notifications"))
    }
}
