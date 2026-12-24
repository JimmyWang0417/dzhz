package com.xjtu.toolbox.web

import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.core.net.createToolboxClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

/** 会话还没换完就发消息：发到该去的那条，去不了就把话还给输入框。 */
@OptIn(ExperimentalCoroutinesApi::class)
class WebAgentSwitchTest {
    /** 每条会话什么时候返回由测试放行；放行 false = 这次失败。 */
    private val gates = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private var created = 0

    private fun gate(id: String) = gates.getOrPut(id) { CompletableDeferred() }

    private suspend fun TestScope.withSession(block: suspend TestScope.(WebAgentSession) -> Unit) {
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val path = request.url.encodedPath
                var ok = true
                val data = when {
                    request.method == HttpMethod.Post -> {
                        val id = "new${++created}"
                        ok = gate(id).await()
                        """{"session":{"id":"$id"}}"""
                    }
                    path.endsWith("/sessions") -> """{"sessions":[]}"""
                    else -> {
                        ok = gate(path.substringAfterLast('/')).await()
                        "{}"
                    }
                }
                respond(
                    if (ok) """{"code":0,"data":$data}""" else """{"code":1,"message":"没换成"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, "application/json"),
                )
            }
        }
        createToolboxClient(engine = engine).use { client ->
            val session = WebAgentSession(client, backgroundScope)
            try {
                block(session)
            } finally {
                session.dispose()
            }
        }
    }

    private suspend fun TestScope.open(session: WebAgentSession, id: String) {
        gate(id).complete(true)
        session.switchSession(id)
        settle()
        assertEquals(id, session.currentSessionId)
    }

    private suspend fun TestScope.settle() {
        repeat(5) {
            advanceUntilIdle()
            testScheduler.runCurrent()
        }
    }

    @Test
    fun supersededSendGoesBackToTheComposer() = runTest {
        withSession { session ->
            open(session, "a")
            session.switchSession("b")
            settle()
            session.sendMessage("给 b 的话", AgentConfig())
            session.switchSession("c")
            gate("c").complete(true)
            settle()
            gate("b").complete(true)
            settle()
            assertEquals("c", session.currentSessionId)
            assertEquals("给 b 的话", session.unsent)
            assertTrue(session.messages.isEmpty())
        }
    }

    @Test
    fun failedSwitchReturnsTextWithoutTouchingTheDraft() = runTest {
        withSession { session ->
            open(session, "a")
            session.switchSession("b")
            settle()
            session.sendMessage("没发出去", AgentConfig())
            gate("b").complete(false)
            settle()
            assertEquals("a", session.currentSessionId)
            assertEquals("没发出去", session.unsent)
            assertNull(session.draft)
        }
    }

    @Test
    fun firstMessageUsesTheConversationBeingCreated() = runTest {
        withSession { session ->
            session.newSession()
            settle()
            session.sendMessage("第一句", AgentConfig())
            settle()
            gate("new1").complete(true)
            settle()
            assertEquals("new1", session.currentSessionId)
            assertEquals(1, created)
            assertEquals("第一句", session.messages.first().content)
        }
    }
}
