package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ss.SsActivity
import com.xjtu.toolbox.ss.SsActivityDetail
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityStatus
import com.xjtu.toolbox.ss.SsApplyMode
import io.ktor.client.engine.mock.respond
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AgentSharedContractsTest {
    @Test fun hashedAgentMemoryStorePersistsAcrossRestartsWithoutRowRouting() {
        val account = "20260001"
        val name = "agent_memory_" + casSha256(account.encodeToByteArray()).toHexString()
        assertFalse(isPhoneSessionStore(name))
        assertNull(CollectionRows.layout(name))
        assertTrue(isPhoneSessionStore("agent_memory_session_0"))

        val store = keyValueStore(name)
        try {
            store.putString("k", "v")
            assertEquals("v", keyValueStore(name).getString("k"))
            store.clear()
            assertNull(keyValueStore(name).getString("k"))
        } finally {
            store.clear()
        }
    }

    @Test fun selfTodoPartitionsKeepSyncedItemsSeparateFromLocalAndAgentTodos() {
        val id = System.nanoTime().toString()
        val a = "agent_todo_a_$id"
        val b = "agent_todo_b_$id"
        try {
            val added = assertNotNull(SelfTodoStore.create("交实验报告", source = "agent", account = a))
            val synced = assertNotNull(SelfTodoStore.create("滴答同步", source = "dida", account = a))
            assertTrue(SelfTodoStore.open(b).isEmpty())
            val localA = SelfTodoStore.open(a).filter { it.source == "local" || it.source == "agent" }
            assertEquals(listOf(added.id), localA.map { it.id })
            SelfTodoStore.complete(added.id, account = a)
            assertTrue(SelfTodoStore.open(a).none { it.id == added.id })
            assertTrue(SelfTodoStore.open(a).any { it.id == synced.id })
        } finally {
            keyValueStore("self_todos${com.xjtu.toolbox.platform.collectionSuffix(a)}").clear()
            keyValueStore("self_todos${com.xjtu.toolbox.platform.collectionSuffix(b)}").clear()
        }
    }

    @Test fun ssActivityEndpointsAndApplyBlockersEnforceWriteBoundaries() {
        assertTrue(SsActivityEndpoint.LIST.readOnly)
        assertTrue(SsActivityEndpoint.DETAIL.readOnly)
        assertTrue(SsActivityEndpoint.MINE.readOnly)
        assertFalse(SsActivityEndpoint.CHECK.readOnly)
        assertFalse(SsActivityEndpoint.APPLY.readOnly)
        assertFalse(SsActivityEndpoint.CANCEL.readOnly)
        assertFalse(SsActivityEndpoint.SIGN.readOnly)

        val base = SsActivity(
            id = "hd-1", title = "讲座", type = "学术", org = "教务",
            start = "2026-12-30 14:00:00", end = "2026-12-30 16:00:00",
            status = SsActivityStatus.UPCOMING, participants = 10, points = "1", cover = null,
        )
        val open = SsActivityDetail(
            base = base, contentHtml = "", notice = "", place = "主楼",
            needApply = true, applyMode = SsApplyMode.ONE_CLICK,
            applyStart = "2026-12-20 00:00:00", applyEnd = "2026-12-29 23:59:59",
            quota = 100, needReview = false, applied = false, canCancel = false, onsiteSignIn = false,
        )
        val now = LocalDateTime(2026, 12, 24, 12, 0)
        assertNull(open.applyBlocker(now))
        assertNotNull(open.copy(applied = true).applyBlocker(now))
        assertNotNull(open.copy(needApply = false).applyBlocker(now))
        assertNotNull(open.copy(applyMode = SsApplyMode.GROUP).applyBlocker(now))
        assertNotNull(open.copy(applyEnd = "2026-12-23 23:59:59").applyBlocker(now))
        assertNotNull(open.copy(base = base.copy(status = SsActivityStatus.ENDED)).applyBlocker(now))
    }

    @kotlin.test.Test fun ktorAgentTitleGenHandlesChatFallbackReasoningAndResponses() = kotlinx.coroutines.runBlocking {
        val requests = mutableListOf<Pair<String, String>>()
        val replies = ArrayDeque<Pair<io.ktor.http.HttpStatusCode, String>>()
        val http = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { req ->
            val body = (req.body as io.ktor.http.content.TextContent).text
            requests += req.url.encodedPath to body
            val (status, json) = replies.removeFirst()
            respond(
                content = json,
                status = status,
                headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "application/json"),
            )
        }) { followRedirects = false }
        http.use { client ->
            val customChat = com.xjtu.toolbox.agent.AgentConfig(
                provider = com.xjtu.toolbox.agent.AgentConfig.PROVIDER_CUSTOM,
                baseUrl = "https://models.invalid/v1",
                apiKey = "fixture-key",
                model = "custom-model",
                apiFormat = com.xjtu.toolbox.agent.AgentConfig.API_CHAT,
            )
            // 1. Disables thinking and ignores reasoning_content when content is missing.
            replies += io.ktor.http.HttpStatusCode.OK to """{"choices":[{"message":{"content":"","reasoning_content":"内部思考"}}]}"""
            assertNull(com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat, "这周有考试吗", "", client))
            assertTrue(""""thinking":{"type":"disabled"}""" in requests.last().second)
            assertTrue(""""reasoning_effort":"none"""" in requests.last().second)

            // 2. Rejects meta-description titles.
            replies += io.ktor.http.HttpStatusCode.OK to """{"choices":[{"message":{"content":"用户询问考试"}}]}"""
            assertNull(com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat, "这周有考试吗", "", client))

            // 3. HTTP 400 falls back without thinking/reasoning_effort/temperature/max_tokens.
            replies += io.ktor.http.HttpStatusCode.BadRequest to """{"error":"unknown field"}"""
            replies += io.ktor.http.HttpStatusCode.OK to """{"choices":[{"message":{"content":"「本周考试。」"}}]}"""
            assertEquals("本周考试", com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat, "这周有考试吗", "", client))
            val fallbackBody = requests.last().second
            assertFalse("thinking" in fallbackBody)
            assertFalse("reasoning_effort" in fallbackBody)
            assertFalse("max_tokens" in fallbackBody)

            // 4. Responses format parses only message output_text and retries on 400.
            val responsesCfg = customChat.copy(apiFormat = com.xjtu.toolbox.agent.AgentConfig.API_RESPONSES)
            replies += io.ktor.http.HttpStatusCode.BadRequest to """{"error":"no reasoning"}"""
            replies += io.ktor.http.HttpStatusCode.OK to """{"output":[{"type":"reasoning","summary":"思考"},{"type":"message","content":[{"type":"output_text","text":"实验日程"}]}]}"""
            assertEquals("实验日程", com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(responsesCfg, "把实验加日程", "", client))
            assertEquals("/v1/responses", requests.last().first)
            assertFalse("reasoning" in requests.last().second)

            // 5. Rejects non-HTTPS custom endpoint, blank key, and stale owner without making requests.
            val countBefore = requests.size
            assertNull(com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat.copy(baseUrl = "http://models.invalid/v1"), "hi", "", client))
            assertNull(com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat.copy(apiKey = " "), "hi", "", client))
            assertNull(com.xjtu.toolbox.agent.KtorAgentTitleGen.generate(customChat, "hi", "", client) { false })
            assertEquals(countBefore, requests.size)
        }
    }

    @kotlin.test.Test fun safeHttpsImageLoaderRejectsUnsafeSchemesHostsTypesAndOversize() = kotlinx.coroutines.runBlocking {
        assertNotNull(com.xjtu.toolbox.agent.safeHttpsImageUrl("https://cdn.example.com/a.png"))
        for (bad in listOf(
            "",
            "http://cdn.example.com/a.png",
            "file:///etc/passwd",
            "data:image/png;base64,AAAA",
            "https://user:pass@cdn.example.com/a.png",
            "https://cdn.example.com/a.png#frag",
            "https://localhost/a.png",
            "https://api.localhost/a.png",
            "https://printer.local/a.png",
            "https://svc.internal/a.png",
            "https://127.0.0.1/a.png",
            "https://10.0.0.1/a.png",
            "https://172.16.0.1/a.png",
            "https://192.168.1.1/a.png",
            "https://169.254.169.254/latest/meta-data",
            "https://100.64.0.1/a.png",
            "https://0.0.0.0/a.png",
            "https://[::1]/a.png",
            "https://2130706433/a.png",
            "https://0x7f000001/a.png",
            "https://intranet/a.png",
        )) {
            assertNull(com.xjtu.toolbox.agent.safeHttpsImageUrl(bad), bad)
        }

        var calls = 0
        val http = io.ktor.client.HttpClient(io.ktor.client.engine.mock.MockEngine { req ->
            calls++
            when (req.url.encodedPath) {
                "/ok.png" -> respond(
                    content = byteArrayOf(1, 2, 3, 4),
                    status = io.ktor.http.HttpStatusCode.OK,
                    headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "image/png"),
                )
                "/redirect.png" -> respond(
                    content = byteArrayOf(),
                    status = io.ktor.http.HttpStatusCode.Found,
                )
                "/html.png" -> respond(
                    content = "<html/>".encodeToByteArray(),
                    status = io.ktor.http.HttpStatusCode.OK,
                    headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "text/html"),
                )
                "/declared-big.png" -> respond(
                    content = byteArrayOf(1, 2),
                    status = io.ktor.http.HttpStatusCode.OK,
                    headers = io.ktor.http.headersOf(
                        io.ktor.http.HttpHeaders.ContentType to listOf("image/png"),
                        io.ktor.http.HttpHeaders.ContentLength to listOf("99"),
                    ),
                )
                "/stream-big.png" -> respond(
                    content = ByteArray(11) { 7 },
                    status = io.ktor.http.HttpStatusCode.OK,
                    headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "image/png"),
                )
                else -> respond(
                    content = byteArrayOf(),
                    status = io.ktor.http.HttpStatusCode.OK,
                    headers = io.ktor.http.headersOf(io.ktor.http.HttpHeaders.ContentType, "image/png"),
                )
            }
        }) { followRedirects = false }
        http.use { client ->
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("http://cdn.example.com/ok.png", client, maxBytes = 10))
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/ok.png", client, maxBytes = 10, current = { false }))
            assertEquals(0, calls)

            assertEquals(listOf<Byte>(1, 2, 3, 4),
                com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/ok.png", client, maxBytes = 10)?.toList())
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/redirect.png", client, maxBytes = 10))
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/html.png", client, maxBytes = 10))
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/declared-big.png", client, maxBytes = 10))
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/stream-big.png", client, maxBytes = 10))
            assertNull(com.xjtu.toolbox.agent.fetchSafeHttpsImageBytes("https://cdn.example.com/empty.png", client, maxBytes = 10))
        }
    }
}
