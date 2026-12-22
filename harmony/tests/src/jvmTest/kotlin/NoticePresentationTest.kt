package com.xjtu.toolbox.notification

import com.xjtu.toolbox.agent.AgentConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlinx.datetime.LocalDate
import kotlin.test.*

class NoticePresentationTest {
    private fun item(n: Int) = Notification("标题$n", "https://example.invalid/$n", NotificationSource.JWC,
        date = LocalDate(2026, 10, 1))

    @Test fun onlyLatestExactActionCanBeUsedOnceInItsOwnSession() {
        var serial = 0
        val actions = NoticeActions { (++serial).toString() }
        val base = "xjtu://notification"
        val batch = assertNotNull(NoticePresentation.from(listOf(item(1))))
        val first = actions.prepare(base, batch)
        actions.replace(first)
        val second = actions.prepare(base, batch)
        actions.replace(second)
        assertNotEquals(second.click, second.ask)
        assertNull(actions.consume(first.ask))
        assertNull(actions.consume(second.ask + "&q=forged"))
        assertNull(NoticeActions { "other" }.consume(second.ask))
        assertSame(second, actions.consume(second.ask))
        assertNull(actions.consume(second.click))
        actions.replace(first)
        actions.replace(null)
        assertNull(actions.consume(first.click))
    }

    @Test fun emptyAndSingle() {
        assertNull(NoticePresentation.from(emptyList()))
        val first = item(1)
        val batch = assertNotNull(NoticePresentation.from(listOf(first), mapOf(first.link to "要报名")))
        assertEquals(first.source.displayName, batch.title)
        assertEquals("【要报名】标题1", batch.text)
        assertEquals(first.link, batch.singleLink)
        assertNull(NoticePresentation.from(listOf(first.copy(link = "")))?.singleLink)
    }

    @Test fun multipleUsesListAndLimitsDraftAndReadReceiptsToDisplayedRows() {
        val items = (1..8).map(::item)
        val batch = assertNotNull(NoticePresentation.from(items))
        assertEquals("8 条新通知", batch.text)
        assertEquals("教务通知", batch.title)
        assertEquals(items.take(5), batch.shown)
        assertEquals(items.take(5).map { "notice:${it.link}" }, batch.inboxIds)
        assertEquals(5, batch.lines.size)
        assertNull(batch.singleLink)
    }
}

class NoticeLabelRequestTest {
    private val chat = AgentConfig(model = "model", apiFormat = AgentConfig.API_CHAT)
    private val items = (1..8).map {
        Notification("标题$it", "https://private.invalid/$it", NotificationSource.JWC, "正文不能外发", listOf("分类"))
    }
    private val response = """{"tags":[{"i":1,"tag":"要报名"},{"i":6,"tag":"可忽略"}]}"""

    @Test fun minimalPayload() = runTest {
        var body = ""
        val tags = NoticeLabelRequest.labels(items, chat, { true }) { body = it.toString(); response }
        val request = Json.parseToJsonElement(body).jsonObject
        assertEquals(setOf("model", "messages", "stream"), request.keys)
        val messages = request.getValue("messages").jsonArray
        assertEquals(2, messages.size)
        assertEquals(NoticeAiTags.INSTRUCTION, messages.first().jsonObject.getValue("content").jsonPrimitive.content)
        assertEquals(NoticeAiTags.input(items.take(5)), messages.last().jsonObject.getValue("content").jsonPrimitive.content)
        assertFalse(listOf("标题6", "正文不能外发", "private.invalid").any { it in body })
        assertEquals(mapOf(items.first().link to "要报名"), tags)
    }

    @Test fun selectedFormatNeverImportsIdentityToolsOrConversation() = runTest {
        for (provider in listOf(AgentConfig.PROVIDER_OPENAI, AgentConfig.PROVIDER_DEEPSEEK)) {
            val selected = AgentConfig(provider = provider, model = "chosen", apiKey = "hidden-key",
                assistantName = "hidden-name", persona = "hidden-persona", mcpEnabled = true,
                mcpToken = "hidden-token", searchApiKey = "hidden-search")
            val requests = mutableListOf<JsonObject>()
            val tags = NoticeLabelRequest.labels(items, selected, { true }) { requests += it; response }
            val request = requests.single()
            assertEquals("chosen", request.getValue("model").jsonPrimitive.content)
            assertFalse("tools" in request)
            if (provider == AgentConfig.PROVIDER_OPENAI) {
                assertEquals(JsonPrimitive(false), request["store"])
                assertTrue("input" in request)
            } else {
                assertTrue("system" in request && "messages" in request)
            }
            val body = request.toString()
            assertTrue("标题5" in body)
            assertFalse(listOf("hidden-", "标题6", "正文不能外发", "private.invalid").any { it in body })
            assertEquals(mapOf(items.first().link to "要报名"), tags)
        }
    }

    @Test fun disabledOrSwitchedDoesNotUseOldLabels() = runTest {
        assertTrue(NoticeLabelRequest.labels(items, chat, { false }) { fail("disabled") }.isEmpty())
        var current = true
        assertTrue(NoticeLabelRequest.labels(items, chat, { current }) { current = false; response }.isEmpty())
    }

    @Test fun generationFailuresLeavePlainNoticesAndCancellationEscapes() = runTest {
        assertTrue(NoticeLabelRequest.labels(items, chat, { true }) { error("network") }.isEmpty())
        assertTrue(NoticeLabelRequest.labels(items, chat, { true }) { "invalid" }.isEmpty())
        assertTrue(NoticeLabelRequest.labels(items, chat, { true }) { kotlinx.coroutines.delay(21_000); response }.isEmpty())
        assertFailsWith<CancellationException> {
            NoticeLabelRequest.labels(items, chat, { true }) { throw CancellationException() }
        }
    }
}
