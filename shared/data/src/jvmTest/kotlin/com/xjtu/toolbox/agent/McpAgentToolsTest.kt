package com.xjtu.toolbox.agent

import com.sun.net.httpserver.HttpServer
import com.xjtu.toolbox.util.AppJson
import java.net.InetSocketAddress
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import kotlin.test.*

class McpAgentToolsTest {
    @Test
    fun httpInitializationPaginationSseAndPerCallApproval() = runBlocking {
        val methods = mutableListOf<String>()
        var calls = 0
        var approved = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/mcp") { exchange ->
            val input = AppJson.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
            val method = input["method"]!!.jsonPrimitive.content
            methods += method
            assertEquals("Bearer test-secret", exchange.requestHeaders.getFirst("Authorization"))
            assertTrue(exchange.requestHeaders.getFirst("Accept").contains("text/event-stream"))
            if (method != "initialize") {
                assertEquals("session-test", exchange.requestHeaders.getFirst("Mcp-Session-Id"))
                assertEquals("2025-06-18", exchange.requestHeaders.getFirst("MCP-Protocol-Version"))
            }
            if (method == "notifications/initialized") {
                exchange.sendResponseHeaders(202, -1); exchange.close()
            } else {
                val result = when (method) {
                    "initialize" -> """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}"""
                    "tools/list" -> if (input["params"]?.jsonObject?.get("cursor") == null)
                        """{"tools":[{"name":"list_tasks","inputSchema":{"type":"object"}}],"nextCursor":"second"}"""
                        else """{"tools":[{"name":"create_task","inputSchema":{"type":"object"}}]}"""
                    else -> { calls++; """{"content":[{"type":"text","text":"created"}]}""" }
                }
                val response = """{"jsonrpc":"2.0","id":${input["id"]},"result":$result}"""
                val sse = method == "tools/call"
                val body = (if (sse) ": heartbeat\n\ndata: $response\n\n" else response).toByteArray()
                exchange.responseHeaders.add("Content-Type", if (sse) "text/event-stream" else "application/json")
                if (method == "initialize") exchange.responseHeaders.add("Mcp-Session-Id", "session-test")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        server.start()
        try {
            val service = McpServer("1", endpoint = "http://127.0.0.1:${server.address.port}/mcp", token = "test-secret")
            val tools = McpAgentTools(listOf(service), confirm = { endpoint, tool, arguments ->
                assertEquals(service.endpoint, endpoint)
                assertEquals("create_task", tool)
                assertTrue(arguments.contains("meeting"))
                approved
            })
            assertEquals(2, AppJson.parseToJsonElement(tools.execute("mcp_list_tools", "{}").substringBefore('\n')).jsonArray.size)
            assertEquals(listOf("initialize", "notifications/initialized", "tools/list", "tools/list"), methods)
            val args = """{"name":"create_task","arguments":{"title":"meeting"}}"""
            assertTrue(tools.execute("mcp_call_tool", args).contains("未执行"))
            assertEquals(0, calls)
            approved = true
            assertTrue(tools.execute("mcp_call_tool", args).contains("created"))
            assertEquals(1, calls)
            assertFailsWith<IllegalArgumentException> { tools.execute("mcp_call_tool", """{"name":"unknown","arguments":{}}""") }
            assertEquals(1, calls)
        } finally { server.stop(0) }
    }

    private fun withServer(handler: (com.sun.net.httpserver.HttpExchange, id: String, method: String) -> Unit, block: suspend (McpServer) -> Unit) {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = java.util.concurrent.Executors.newCachedThreadPool { Thread(it).apply { isDaemon = true } }
        server.createContext("/mcp") { exchange ->
            val input = AppJson.parseToJsonElement(exchange.requestBody.readBytes().decodeToString()).jsonObject
            handler(exchange, input["id"].toString(), input["method"]!!.jsonPrimitive.content)
        }
        server.start()
        try {
            runBlocking { block(McpServer("1", endpoint = "http://127.0.0.1:${server.address.port}/mcp?key=hidden")) }
        } finally { server.stop(0) }
    }

    @Test
    fun sseResultReturnsWhileStreamStaysOpen() {
        val release = java.util.concurrent.CountDownLatch(1)
        try {
            withServer({ exchange, id, method ->
                if (method == "notifications/initialized") {
                    exchange.sendResponseHeaders(202, -1); exchange.close()
                } else {
                    val result = if (method == "initialize") """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}"""
                        else """{"tools":[{"name":"a"}]}"""
                    exchange.responseHeaders.add("Content-Type", "text/event-stream")
                    exchange.sendResponseHeaders(200, 0)
                    exchange.responseBody.write("data: {\"jsonrpc\":\"2.0\",\"id\":$id,\"result\":$result}\n\n".toByteArray())
                    exchange.responseBody.flush()
                    release.await(30, java.util.concurrent.TimeUnit.SECONDS)
                    exchange.close()
                }
            }) { service ->
                assertEquals("连接成功，可用工具 1 个", kotlinx.coroutines.withTimeout(10_000) { McpAgentTools.test(service) })
            }
        } finally { release.countDown() }
    }

    @Test
    fun oversizedResponseStopsEarlyAndErrorsHideEndpoint() {
        var sent = 0L
        withServer({ exchange, _, _ ->
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, 0)
            val chunk = ByteArray(65_536) { ' '.code.toByte() }
            runCatching { repeat(1_600) { exchange.responseBody.write(chunk); sent += chunk.size } }
            exchange.close()
        }) { service ->
            assertEquals("MCP 响应过长", assertFailsWith<IllegalArgumentException> { McpAgentTools.test(service) }.message)
        }
        assertTrue(sent < 50_000_000, "超过上限后应当断开，实际收了 $sent 字节")
        withServer({ exchange, _, _ -> exchange.close() }) { service ->
            val message = assertFailsWith<java.io.IOException> { McpAgentTools.test(service) }.message.orEmpty()
            assertEquals("MCP 连接失败，请检查网络与服务地址", message)
        }
    }

    @Test
    fun plainHttpRemoteEndpointsAreRejectedBeforeSendingSecrets() = runBlocking {
        assertFailsWith<IllegalArgumentException> { McpAgentTools.test(McpServer("1", endpoint = "http://example.com/mcp", token = "secret")) }
        Unit
    }

    @Test
    fun severalServersAreListedTogetherAndOneFailureDoesNotHideTheOthers() {
        val reply = { exchange: com.sun.net.httpserver.HttpExchange, id: String, method: String ->
            if (method == "notifications/initialized") {
                exchange.sendResponseHeaders(202, -1); exchange.close()
            } else {
                val result = when (method) {
                    "initialize" -> """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}"""
                    "tools/list" -> """{"tools":[{"name":"search"}]}"""
                    else -> """{"content":[]}"""
                }
                val body = """{"jsonrpc":"2.0","id":$id,"result":$result}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }
        withServer(reply) { service ->
            val asked = mutableListOf<String>()
            val tools = McpAgentTools(
                listOf(service.copy(name = "资料"), service.copy(id = "2", name = "资料"), McpServer("3", "坏的", "http://example.com/mcp")),
                confirm = { endpoint, _, _ -> asked += endpoint; true },
            )
            val listed = AppJson.parseToJsonElement(tools.execute("mcp_list_tools", "{}")).jsonArray.map { it.jsonObject }
            assertEquals(listOf("资料", "资料 (2)", "坏的"), listed.map { it["server"]!!.jsonPrimitive.content })
            assertTrue("error" in listed.last())
            // 两个服务都有同名工具：不猜，要求指明
            assertFailsWith<IllegalArgumentException> { tools.execute("mcp_call_tool", """{"name":"search","arguments":{}}""") }
            assertEquals(emptyList(), asked)
            assertTrue("content" in tools.execute("mcp_call_tool", """{"name":"search","arguments":{},"server":"资料 (2)"}"""))
            assertEquals(1, asked.size)
        }
    }

    @Test
    fun unknownCatalogsAndUnknownNamesAreNotGuessed() {
        withServer({ exchange, id, method ->
            if (method == "notifications/initialized") {
                exchange.sendResponseHeaders(202, -1); exchange.close()
            } else {
                val result = if (method == "initialize") """{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}"""
                    else """{"tools":[{"name":"search"}]}"""
                val body = """{"jsonrpc":"2.0","id":$id,"result":$result}""".toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(200, body.size.toLong())
                exchange.responseBody.use { it.write(body) }
            }
        }) { service ->
            var asked = 0
            val confirm: suspend (String, String, String) -> Boolean = { _, _, _ -> asked++; true }
            // 连不上的那个服务可能也有 search，不能默认选连得上的
            val two = McpAgentTools(listOf(service.copy(name = "资料"), McpServer("2", "坏的", "http://example.com/mcp")), confirm)
            two.execute("mcp_list_tools", "{}")
            assertFailsWith<IllegalArgumentException> { two.execute("mcp_call_tool", """{"name":"search","arguments":{}}""") }
            // 只剩一个服务时，指名别的服务也不能改发给它
            val one = McpAgentTools(listOf(service.copy(name = "资料")), confirm)
            assertFailsWith<IllegalArgumentException> { one.execute("mcp_call_tool", """{"name":"search","arguments":{},"server":"旧的"}""") }
            assertEquals(0, asked)
        }
    }

    @Test
    fun longCatalogsArePagedWithoutLosingTools() {
        val tools = (1..12).map { buildJsonObject { put("name", "tool$it"); put("description", "说".repeat(3_000)) } } +
            buildJsonObject { put("name", "huge"); put("description", "x"); put("inputSchema", "s".repeat(20_000)) }
        val names = mutableListOf<String>()
        var page = 1
        while (true) {
            val text = McpAgentTools.toolPage(tools, page++)
            assertTrue(text.length <= 12_000)
            names += AppJson.parseToJsonElement(text.substringBefore('\n')).jsonArray.map { it.jsonObject["name"]!!.jsonPrimitive.content }
            if ("page=" !in text) break
        }
        assertEquals((1..12).map { "tool$it" } + "huge", names)
    }
}
