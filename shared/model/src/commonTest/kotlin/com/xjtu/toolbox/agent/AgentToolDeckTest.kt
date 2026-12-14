package com.xjtu.toolbox.agent

import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class AgentToolDeckTest {

    private fun def(name: String, description: String, params: String = """{"type":"object","properties":{}}""") =
        AppJson.parseToJsonElement(
            """{"type":"function","function":{"name":"$name","description":"$description","parameters":$params}}""",
        ).jsonObject

    private val deck = AgentToolDeck(listOf(
        def("get_grades", "本人成绩"),
        def("get_fitness_score", "体测成绩与各项得分"),
        def("set_alarm", "设一个系统闹钟"),
        def("plugin_weather__now", "插件：天气预报"),
    ))

    @Test fun 常驻与目录按名单分开() {
        assertEquals(listOf("get_grades"), deck.resident.map { AgentToolDeck.nameOf(it) })
        assertEquals(listOf("get_fitness_score", "set_alarm", "plugin_weather__now"), deck.deferred.map { AgentToolDeck.nameOf(it) })
        assertTrue(deck.isDeferred("set_alarm"))
        assertTrue(!deck.isDeferred("get_grades"))
    }

    @Test fun 中文按相邻两字检索() {
        assertEquals("get_fitness_score", AgentToolDeck.nameOf(deck.search("体测成绩").first()))
        assertEquals("set_alarm", AgentToolDeck.nameOf(deck.search("闹钟").single()))
        assertEquals("plugin_weather__now", AgentToolDeck.nameOf(deck.search("weather").single()))
        assertTrue(deck.search("  ").isEmpty())
    }

    @Test fun 历史里认回放出过的工具() {
        val discovery = deck.discoveryReply(deck.search("闹钟"), emptySet())
        val history = buildJsonArray {
            add(buildJsonObject {
                put("role", "assistant")
                put("tool_calls", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "s1"); put("type", "function")
                        put("function", buildJsonObject { put("name", AgentToolDeck.SEARCH); put("arguments", "{}") })
                    })
                })
            })
            add(buildJsonObject {
                put("role", "tool"); put("tool_call_id", "s1")
                put("content", discovery.text)
                put(AgentToolDeck.DISCOVERY_KEY, discovery.released)
            })
        }
        assertEquals(setOf("set_alarm"), deck.surfacedIn(history))
        val changedOwner = AgentToolDeck(deck.deferred) { "changed-owner" }
        val changedSchema = AgentToolDeck(listOf(def("set_alarm", "different", """{"type":"string"}""")))
        assertTrue(changedOwner.surfacedIn(history).isEmpty())
        assertTrue(changedSchema.surfacedIn(history).isEmpty())
    }

    @Test fun discoveryReturnsOneOversizedEntryInFullAndDoesNotRepeatSchemas() {
        val small = def("small-tool", "a small tool")
        val large = def("large-tool", "x".repeat(13_000))
        val catalog = AgentToolDeck(listOf(large, small))
        val first = catalog.discoveryReply(catalog.deferred, emptySet())
        val repeat = catalog.discoveryReply(listOf(large), first.released.keys)
        assertEquals(setOf("large-tool"), first.released.keys)
        assertTrue(first.text.contains("x".repeat(13_000)))
        assertTrue(first.text.contains("input_schema:"))
        assertTrue(repeat.text.contains("large-tool"))
        assertTrue(!repeat.text.contains("input_schema:") && repeat.released.isEmpty())
    }

    @Test fun coercedNumbersMatchNumberEnumsByValue() {
        val schema = AppJson.parseToJsonElement(
            """{"properties":{"rate":{"type":"number","enum":[1,2]}}}""",
        ).jsonObject
        for (x in listOf("1", "1.0", "\"1\"")) {
            val input = AppJson.parseToJsonElement("""{"rate":$x}""").jsonObject
            assertTrue(AgentSchemaCheck.errors(schema, input).isEmpty())
            assertTrue(AgentSchemaCheck.errors(schema, AgentSchemaCheck.coerce(schema, input)).isEmpty())
        }
        val invalid = AppJson.parseToJsonElement("""{"rate":"1.5"}""").jsonObject
        assertTrue(AgentSchemaCheck.errors(schema, AgentSchemaCheck.coerce(schema, invalid)).isNotEmpty())
    }

    @Test fun schema校验报路径() {
        val schema = AppJson.parseToJsonElement(
            """{"type":"object","properties":{"hour":{"type":"integer"},"mode":{"type":"string","enum":["a","b"]}},"required":["hour"],"additionalProperties":false}""",
        ).jsonObject
        fun errors(input: String) = AgentSchemaCheck.errors(schema, AppJson.parseToJsonElement(input))
        assertTrue(errors("""{"hour":7}""").isEmpty())
        assertTrue(errors("""{"hour":"7"}""").isEmpty(), "数字写成字符串放行")
        assertEquals(listOf("input.hour: 必填"), errors("""{}"""))
        assertEquals(listOf("input.mode: 取值须为 a/b"), errors("""{"hour":1,"mode":"c"}"""))
        assertEquals(listOf("input.x: 不认的字段"), errors("""{"hour":1,"x":1}"""))
        assertEquals(listOf("input.hour: 期望 integer"), errors("""{"hour":"七点"}"""))
    }

    @Test fun 必填只看键在不在() {
        val schema = AppJson.parseToJsonElement(
            """{"type":"object","properties":{"v":{"type":"null"},"s":{"type":"string"}},"required":["v"]}""",
        ).jsonObject
        assertTrue(AgentSchemaCheck.errors(schema, AppJson.parseToJsonElement("""{"v":null}""")).isEmpty())
        assertEquals(listOf("input.s: 期望 string"), AgentSchemaCheck.errors(schema, AppJson.parseToJsonElement("""{"v":null,"s":null}""")))
    }

    @Test fun 字符串数字按schema换成原生类型() {
        val schema = AppJson.parseToJsonElement(
            """{"type":"object","properties":{"n":{"type":"integer"},"f":{"type":"number"},"b":{"type":"boolean"},"s":{"type":"string"},"xs":{"type":"array","items":{"type":"integer"}}}}""",
        ).jsonObject
        val out = AgentSchemaCheck.coerce(schema, AppJson.parseToJsonElement("""{"n":"8","f":"1.5","b":"true","s":"8","xs":["1",2],"x":"9"}""").jsonObject)
        assertEquals(AppJson.parseToJsonElement("""{"n":8,"f":1.5,"b":true,"s":"8","xs":[1,2],"x":"9"}"""), out)
    }
}
