package com.xjtu.toolbox.web

import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.core.net.CampusAccountsApi
import com.xjtu.toolbox.core.net.createToolboxClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class WebAccountsControllerTest {
    @Test
    @OptIn(ExperimentalCoroutinesApi::class)
    fun staleLoadFinishesBeforeSwitchCanPublish() = runTest {
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                val path = request.url.encodedPath
                calls += path
                val data = when (path) {
                    "/api/accounts" -> {
                        if (calls.size > 1) {
                            refreshStarted.complete(Unit)
                            releaseRefresh.await()
                        }
                        snapshot("a")
                    }
                    "/api/accounts/switch" -> """{"changed":true,"snapshot":${snapshot("b")}}"""
                    else -> error("Unexpected request: $path")
                }
                respond("""{"code":0,"data":$data}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        createToolboxClient(engine = engine).use { client ->
            val accounts = WebAccountsController(CampusAccountsApi(client, "https://example.invalid", ApiMode.SERVE))
            accounts.load()
            val refresh = async { accounts.load() }
            refreshStarted.await()
            val switch = async(start = CoroutineStart.UNDISPATCHED) { accounts.switchTo("b") }
            runCurrent()
            assertEquals(listOf("/api/accounts", "/api/accounts"), calls)
            releaseRefresh.complete(Unit)
            refresh.await()
            assertEquals("b", switch.await()?.accountId)
            assertEquals("b", accounts.activeAccountId)
            assertEquals(listOf("/api/accounts", "/api/accounts", "/api/accounts/switch"), calls)
        }
    }

    private fun snapshot(active: String): String =
        """{"authenticated":true,"readOnly":false,"accounts":[{"id":"a","active":${active == "a"}},{"id":"b","active":${active == "b"}}]}"""
}
