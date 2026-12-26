package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.util.toHex
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class PluginRuntimeContractTest {
    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHex()

    private fun toolManifest(
        name: String = "lookup",
        description: String = "查找",
        parametersJson: String = """{"type":"object","properties":{"count":{"type":"integer"},"ratio":{"type":"number"},"tag":{"type":"string"},"flag":{"type":"boolean"},"empty":{"type":"null"},"mode":{"enum":[1,"fast",{"nested":1.0}]},"fixed":{"const":[2,3.0]},"items":{"type":"array","items":{"type":"integer"}}},"required":["count"],"additionalProperties":false}""",
    ): PluginToolManifest = PluginToolManifest(
        name = name,
        definition = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", Json.parseToJsonElement(parametersJson))
            })
        },
    )

    private fun dexRecord(
        id: String = "test.tools",
        name: String = "工具插件",
        enabled: Boolean = true,
        toolsEnabled: Boolean = true,
        apiVersion: Int = 2,
        minAppVersionCode: Int = 100,
        type: String = "dex",
        tools: List<PluginToolManifest> = listOf(toolManifest()),
        disabledTools: List<String> = emptyList(),
    ): PluginRecord = PluginRecord(
        id = id,
        versionCode = 1,
        versionName = "1",
        enabled = enabled,
        toolsEnabled = toolsEnabled,
        disabledTools = disabledTools,
        manifest = PluginManifest(
            apiVersion = apiVersion,
            id = id,
            name = name,
            type = type,
            versionCode = 1,
            minAppVersionCode = minAppVersionCode,
            tools = tools,
        ),
    )

    @Test
    fun parseJsonNumberCanonicalizesWithoutFloatingPointLoss() {
        val zero = CanonicalJsonNumber(negative = false, digits = "0", exponent = 0L)
        for (raw in listOf("0", "-0", "0.0", "0.000", "0e5", "-0.0e9999999999999999999999")) {
            val parsed = parseJsonNumber(raw)
            assertEquals(zero, parsed, "zero mismatch for $raw")
            assertTrue(parsed!!.isInteger)
        }

        val one = CanonicalJsonNumber(negative = false, digits = "1", exponent = 0L)
        for (raw in listOf("1", "1.0", "1.000", "1e0", "100e-2", "0.1e1")) {
            val parsed = parseJsonNumber(raw)
            assertEquals(one, parsed, "one mismatch for $raw")
            assertTrue(parsed!!.isInteger)
        }

        assertNotEquals(parseJsonNumber("9007199254740992"), parseJsonNumber("9007199254740993"))
        assertEquals(
            parseJsonNumber("123456789012345678901234567890"),
            parseJsonNumber("123456789012345678901234567890.00"),
        )
        assertTrue(parseJsonNumber("123456789012345678901234567890.00")!!.isInteger)
        assertTrue(parseJsonNumber("1.5e1")!!.isInteger)
        assertTrue(parseJsonNumber("-42.00")!!.isInteger)
        assertFalse(parseJsonNumber("1.5")!!.isInteger)
        assertFalse(parseJsonNumber("1.5e0")!!.isInteger)
        assertFalse(parseJsonNumber("1e-1")!!.isInteger)

        for (invalid in listOf(
            "", "+1", "01", "-01", ".5", "1.", "1e", "1e+", "NaN", "Infinity",
            " 1", "1 ", "1_000", "1e9999999999999999999999", "1e-9999999999999999999999",
            "1.5e9223372036854775808",
        )) {
            assertNull(parseJsonNumber(invalid), "expected null for $invalid")
        }
    }

    @Test
    fun registeredKmpToolsFiltersAndValidatesArguments() {
        val valid = dexRecord(
            tools = listOf(
                toolManifest("keep"),
                toolManifest("off"),
                PluginToolManifest("bad", buildJsonObject { put("type", "other") }),
            ),
            disabledTools = listOf("off"),
        )
        val records = listOf(
            valid,
            dexRecord(id = "test.disabled", enabled = false),
            dexRecord(id = "test.notools", toolsEnabled = false),
            dexRecord(id = "test.web", type = "web"),
            dexRecord(id = "test.oldapi", apiVersion = 1),
            dexRecord(id = "test.newhost", minAppVersionCode = 200),
        )

        val registered = records.registeredKmpTools(hostVersion = 150, supportedApi = 2).toList()
        assertEquals(1, registered.size)
        val tool = registered.single()
        assertEquals("plugin_10_testDtools_keep", tool.name)

        val defFn = tool.definition()["function"]!!.jsonObject
        assertEquals("plugin_10_testDtools_keep", defFn["name"]!!.jsonPrimitive.content)
        assertEquals("插件「工具插件」：查找", defFn["description"]!!.jsonPrimitive.content)

        // Blank args fail schema validation when required parameters are missing.
        var called = false
        val missingRequired = tool.execute("   ") {
            called = true
            it
        }
        assertFalse(called)
        assertTrue(missingRequired.startsWith("error: invalid_arguments;"))

        // Parameterless tool forwards blank args as-is.
        val noParamTool = KmpRegisteredPluginTool(
            valid,
            PluginToolManifest("echo", buildJsonObject {
                put("type", "function")
                put("function", buildJsonObject { put("name", "echo") })
            }),
        )
        val blankResult = noParamTool.execute("   ") {
            called = true
            it
        }
        assertTrue(called)
        assertEquals("   ", blankResult)

        // Valid complex object including equivalent numeric representations.
        called = false
        val validArgs = """{"count":100e-2,"ratio":1.5,"tag":"ok","flag":true,"empty":null,"mode":{"nested":1},"fixed":[2.0,3],"items":[1.0,2e0]}"""
        val okResult = tool.execute(validArgs) {
            called = true
            "ok:$it"
        }
        assertTrue(called)
        assertTrue(okResult.startsWith("ok:"))

        // Invalid cases must never invoke the callback.
        val invalidCases = listOf(
            "123",
            "{}",
            """{"count":1.5}""",
            """{"count":"1"}""",
            """{"count":1,"ratio":1e9999999999999999999999}""",
            """{"count":1,"tag":1}""",
            """{"count":1,"flag":"true"}""",
            """{"count":1,"empty":false}""",
            """{"count":1,"mode":2}""",
            """{"count":1,"fixed":[2,4]}""",
            """{"count":1,"items":[1,1.2]}""",
            """{"count":1,"extra":true}""",
        )
        for (args in invalidCases) {
            called = false
            val response = tool.execute(args) {
                called = true
                "should_not_run"
            }
            assertFalse(called, "callback ran for $args")
            assertTrue(response.startsWith("error: invalid_arguments;"), "unexpected response for $args: $response")
        }

        // Exact large integer comparison in enum (beyond Double precision).
        val bigIntTool = KmpRegisteredPluginTool(
            dexRecord(),
            toolManifest(
                name = "big",
                parametersJson = """{"type":"object","properties":{"n":{"type":"integer","enum":[9007199254740992]}}}""",
            ),
        )
        assertEquals("hit", bigIntTool.execute("""{"n":9007199254740992.0}""") { "hit" })
        assertTrue(bigIntTool.execute("""{"n":9007199254740993}""") { "miss" }.startsWith("error:"))

        // Schema-valued additionalProperties is validated recursively.
        val mapTool = KmpRegisteredPluginTool(
            dexRecord(),
            toolManifest(
                name = "map",
                parametersJson = """{"type":"object","additionalProperties":{"type":"integer"}}""",
            ),
        )
        assertEquals("hit", mapTool.execute("""{"a":1,"b":2.0}""") { "hit" })
        assertTrue(mapTool.execute("""{"a":1.5}""") { "miss" }.startsWith("error:"))
    }

    @Test
    fun kmpPluginUserProfileRedactsSensitiveFields() {
        val unavailable = Json.parseToJsonElement(kmpPluginUserProfileJson(null)).jsonObject
        assertEquals(false, unavailable["ok"]!!.jsonPrimitive.boolean)
        assertEquals("profile_unavailable", unavailable["error"]!!.jsonPrimitive.content)

        val emptyJson = Json.parseToJsonElement(kmpPluginUserProfileJson(HelloProfile())).jsonObject
        assertEquals("profile_unavailable", emptyJson["error"]!!.jsonPrimitive.content)

        val hello = HelloProfile(
            name = "张三",
            sno = "2201234567",
            sex = 1,
            birthdate = "2004-05-06",
            grade = 2024,
            campusName = "兴庆校区",
            academyName = "仲英书院",
            departmentName = "电信学部",
            professionName = "计算机科学与技术",
            className = "计科2401",
            schoolingLen = 4,
            enterSchoolDate = "2024-09-01",
            cardId = "CARD99999",
            pictureUrl = "https://secret.example/avatar.jpg",
            classTeacherName = "李老师",
            classTeacherPhone = "13800001111",
            counselorName = "王辅导员",
            counselorPhone = "13900002222",
            counselorOffice = "主楼E101",
        )
        val raw = kmpPluginUserProfileJson(hello, identityType = "demo")
        val json = Json.parseToJsonElement(raw).jsonObject
        assertEquals(true, json["ok"]!!.jsonPrimitive.boolean)
        val profile = json["profile"]!!.jsonObject
        assertEquals("张三", profile["name"]!!.jsonPrimitive.content)
        assertEquals("2201234567", profile["studentId"]!!.jsonPrimitive.content)
        assertEquals("demo", profile["identityType"]!!.jsonPrimitive.content)
        assertEquals("电信学部", profile["organization"]!!.jsonPrimitive.content)
        assertEquals(2024, profile["grade"]!!.jsonPrimitive.int)
        assertEquals("兴庆校区", profile["campus"]!!.jsonPrimitive.content)
        assertEquals("仲英书院", profile["academy"]!!.jsonPrimitive.content)
        assertEquals("电信学部", profile["department"]!!.jsonPrimitive.content)
        assertEquals("计算机科学与技术", profile["major"]!!.jsonPrimitive.content)
        assertEquals("计科2401", profile["className"]!!.jsonPrimitive.content)

        for (secret in listOf(
            "2004-05-06", "CARD99999", "avatar.jpg", "李老师", "13800001111",
            "王辅导员", "13900002222", "主楼E101", "2024-09-01", "birthdate", "cardId", "pictureUrl",
        )) {
            assertFalse(secret in raw, "sensitive value leaked: $secret")
        }
        assertEquals("""{"ok":false,"error":"custom"}""", kmpPluginUserProfileError("custom"))
    }

    @Test
    fun readerHandoffEnforcesPluginIdSingleUseGrantAccountEpochAndTtl() {
        val handoff = PluginReaderHandoff()
        val book = "local:0123456789abcdef"
        val owner = "test.reader"
        val other = "test.other"
        val startMs = 10_000L

        assertFalse(handoff.select("BAD", book, "教材", 0, "u1", 1L, startMs))
        assertFalse(handoff.select(owner, "remote:1", "教材", 0, "u1", 1L, startMs))
        assertFalse(handoff.select(owner, "local:xyz", "教材", 0, "u1", 1L, startMs))
        assertFalse(handoff.select(owner, book, "教材", -1, "u1", 1L, startMs))

        assertTrue(handoff.select(owner, book, "线性代数", 2, "u1", 7L, startMs))

        // Role enforcement.
        assertEquals("not_allowed", errorOf(handoff.info(owner, "u1", 7L, startMs, agentCall = true)))
        assertEquals("not_allowed", errorOf(handoff.read(owner, "u1", 7L, startMs, agentCall = false)))

        // Wrong plugin ID is denied without clearing the authorized plugin's selection.
        assertEquals("not_allowed", errorOf(handoff.info(other, "u1", 7L, startMs)))
        val info = Json.parseToJsonElement(handoff.info(owner, "u1", 7L, startMs, supportsText = true)).jsonObject
        assertEquals(true, info["ok"]!!.jsonPrimitive.boolean)
        assertEquals(3, info["page"]!!.jsonPrimitive.int)
        assertEquals(
            sha256("""{"account":"u1","book":"$book","page":2}"""),
            info["noteKey"]!!.jsonPrimitive.content,
        )
        val token = info["selection"]!!.jsonPrimitive.content

        // Wrong plugin ID / wrong token / blank text fail authorization.
        assertEquals("not_allowed", errorOf(handoff.authorize(other, """{"selection":"$token"}""", "u1", 7L, startMs) { _, _ -> "x" }))
        assertEquals("selection_changed", errorOf(handoff.authorize(owner, """{"selection":"wrong"}""", "u1", 7L, startMs) { _, _ -> "x" }))
        assertEquals("no_text", errorOf(handoff.authorize(owner, """{"selection":"$token"}""", "u1", 7L, startMs) { _, _ -> "   " }))

        // Authorize truncates oversized page text to MAX_PAGE_TEXT.
        val oversized = "a".repeat(PluginReaderHandoff.MAX_PAGE_TEXT + 500)
        val auth = Json.parseToJsonElement(
            handoff.authorize(owner, """{"selection":"$token"}""", "u1", 7L, startMs + 1_000L) { _, _ -> oversized },
        ).jsonObject
        assertEquals(true, auth["ok"]!!.jsonPrimitive.boolean)

        // Wrong plugin cannot consume the grant; authorized plugin can read exactly once.
        assertEquals("not_allowed", errorOf(handoff.read(other, "u1", 7L, startMs + 2_000L)))
        val readOnce = Json.parseToJsonElement(handoff.read(owner, "u1", 7L, startMs + 2_000L)).jsonObject
        assertEquals(true, readOnce["ok"]!!.jsonPrimitive.boolean)
        assertEquals(PluginReaderHandoff.MAX_PAGE_TEXT, readOnce["text"]!!.jsonPrimitive.content.length)
        assertEquals("not_authorized", errorOf(handoff.read(owner, "u1", 7L, startMs + 2_001L)))

        // Grant TTL expiry.
        val info2 = Json.parseToJsonElement(handoff.info(owner, "u1", 7L, startMs + 3_000L)).jsonObject
        val token2 = info2["selection"]!!.jsonPrimitive.content
        handoff.authorize(owner, """{"selection":"$token2"}""", "u1", 7L, startMs + 3_000L) { _, _ -> "page body" }
        assertEquals(
            "not_authorized",
            errorOf(handoff.read(owner, "u1", 7L, startMs + 3_000L + PluginReaderHandoff.GRANT_MS)),
        )

        // Account switch permanently invalidates selection even if account reverts.
        assertEquals("no_selection", errorOf(handoff.info(owner, "u2", 7L, startMs + 4_000L)))
        assertEquals("no_selection", errorOf(handoff.info(owner, "u1", 7L, startMs + 4_001L)))

        // Epoch switch invalidates selection.
        assertTrue(handoff.select(owner, book, "高数", 0, "u1", 8L, startMs))
        assertEquals("no_selection", errorOf(handoff.info(owner, "u1", 9L, startMs + 100L)))

        // Selection TTL expiry.
        assertTrue(handoff.select(owner, book, "概率", 1, "u1", 10L, startMs))
        val beforeExpiry = Json.parseToJsonElement(
            handoff.info(owner, "u1", 10L, startMs + PluginReaderHandoff.SELECTION_MS - 1L),
        ).jsonObject
        assertEquals(true, beforeExpiry["ok"]!!.jsonPrimitive.boolean)
        assertEquals("no_selection", errorOf(handoff.info(owner, "u1", 10L, startMs + PluginReaderHandoff.SELECTION_MS)))
    }

    @Test
    fun readerHandoffUsesInjectedSha256AndPreservesNewerSelectionOnStaleAuthorize() {
        var digestCalls = 0
        val syntheticDigest = ByteArray(32) { it.toByte() }
        val handoff = PluginReaderHandoff(sha256 = {
            digestCalls++
            syntheticDigest
        })
        val book = "local:0123456789abcdef"
        val owner = "test.reader"
        assertTrue(handoff.select(owner, book, "旧书", 0, "u1", 1L, 10_000L))
        val infoA = Json.parseToJsonElement(handoff.info(owner, "u1", 1L, 10_000L)).jsonObject
        assertEquals(1, digestCalls)
        assertEquals(syntheticDigest.toHex(), infoA["noteKey"]!!.jsonPrimitive.content)
        val tokenA = infoA["selection"]!!.jsonPrimitive.content

        val authResult = handoff.authorize(owner, """{"selection":"$tokenA"}""", "u1", 1L, 10_000L) { _, _ ->
            // 授权读取期间新选区 B（selectedAtMs = 10_001）覆盖 A；A 必须返回 selection_changed 且不得清掉 B
            assertTrue(handoff.select(owner, book, "新书", 1, "u1", 1L, 10_001L))
            "page A text"
        }
        assertEquals("selection_changed", errorOf(authResult))

        val infoB = Json.parseToJsonElement(handoff.info(owner, "u1", 1L, 10_001L)).jsonObject
        assertEquals(true, infoB["ok"]!!.jsonPrimitive.boolean)
        assertEquals("新书", infoB["title"]!!.jsonPrimitive.content)
        assertEquals(2, infoB["page"]!!.jsonPrimitive.int)
    }

    private fun errorOf(rawJson: String): String {
        val obj = Json.parseToJsonElement(rawJson).jsonObject
        assertEquals(false, obj["ok"]!!.jsonPrimitive.boolean)
        return obj["error"]!!.jsonPrimitive.content
    }
}
