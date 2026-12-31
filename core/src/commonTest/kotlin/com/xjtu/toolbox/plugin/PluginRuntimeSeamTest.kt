package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PluginRuntimeSeamTest {

    private fun record(
        id: String,
        enabled: Boolean = true,
        type: String = "dex",
        apiVersion: Int = 2,
        minAppVersionCode: Int = 100,
        jsRuntime: String = "",
        assistant: PluginReaderAssistant? = null,
        annotations: PluginReaderAnnotations? = null,
    ): PluginRecord = PluginRecord(
        id = id,
        versionCode = 1,
        versionName = "1.0.0",
        enabled = enabled,
        manifest = PluginManifest(
            id = id,
            name = id,
            versionCode = 1,
            type = type,
            apiVersion = apiVersion,
            minAppVersionCode = minAppVersionCode,
            jsRuntime = jsRuntime,
            readerAssistant = assistant,
            readerAnnotations = annotations,
        ),
    )

    @Test
    fun pluginToolCallTargetUsesLengthPrefixedSanitizedName() {
        val target = PluginToolCallTarget(
            record = record("top.dzhz.demo"),
            tool = PluginToolManifest(name = "echo", definition = JsonObject(emptyMap())),
        )
        assertEquals("plugin_13_topDdzhzDdemo_echo", target.name)
    }

    @Test
    fun resolveReaderExtensionsFiltersByEnabledBrokenTypeApiAndHostVersion() {
        val assistant = PluginReaderAssistant(actionLabel = "伴读")
        val annotations = PluginReaderAnnotations(
            ink = listOf(PluginReaderColor(label = "红", rgb = "#ff0000")),
            highlighter = emptyList(),
        )
        val records = listOf(
            record("disabled.plugin", enabled = false, assistant = assistant, annotations = annotations),
            record("broken.plugin", assistant = assistant, annotations = annotations),
            record("web.plugin", type = "web", assistant = assistant, annotations = annotations),
            record("old.api", apiVersion = 1, assistant = assistant, annotations = annotations),
            record("future.host", minAppVersionCode = 999, assistant = assistant, annotations = annotations),
            record("valid.plugin", assistant = assistant, annotations = annotations),
        )
        val resolvedAssistant = PluginReaderExtensionSeam.resolveReaderAssistant(
            records = records,
            hostVersion = 120,
            supportedApi = 2,
            brokenIds = setOf("broken.plugin"),
        )
        assertEquals("valid.plugin", resolvedAssistant?.pluginId)
        assertEquals(assistant, resolvedAssistant?.extension)

        val resolvedAnnotations = PluginReaderExtensionSeam.resolveReaderAnnotations(
            records = records,
            hostVersion = 120,
            supportedApi = 2,
            brokenIds = setOf("broken.plugin"),
        )
        assertEquals("valid.plugin", resolvedAnnotations?.pluginId)
        assertEquals(annotations, resolvedAnnotations?.extension)

        assertNull(
            PluginReaderExtensionSeam.resolveReaderAssistant(
                records = records,
                hostVersion = 50,
                supportedApi = 2,
                brokenIds = setOf("broken.plugin"),
            ),
        )
    }

    @Test
    fun resolveReaderExtensionsChecksJsRuntimeCompatibility() {
        val assistant = PluginReaderAssistant(actionLabel = "伴读")
        val annotations = PluginReaderAnnotations(
            ink = listOf(PluginReaderColor(label = "蓝", rgb = "#1565c0")),
            highlighter = emptyList(),
        )
        val records = listOf(
            record("js.missing", type = "js", jsRuntime = "", assistant = assistant, annotations = annotations),
            record("js.v0", type = "js", jsRuntime = "js-v0", assistant = assistant, annotations = annotations),
            record("js.v2", type = "js", jsRuntime = "js-v2", assistant = assistant, annotations = annotations),
            record("js.v1", type = "js", jsRuntime = JS_RUNTIME_PROTOCOL_V1, assistant = assistant, annotations = annotations),
        )
        assertEquals(
            "js.v1",
            PluginReaderExtensionSeam.resolveReaderAssistant(records, hostVersion = 120, supportedApi = 2)?.pluginId,
        )
        assertEquals(
            "js.v1",
            PluginReaderExtensionSeam.resolveReaderAnnotations(records, hostVersion = 120, supportedApi = 2)?.pluginId,
        )
        assertNull(
            PluginReaderExtensionSeam.resolveReaderAssistant(
                records.filterNot { it.id == "js.v1" },
                hostVersion = 120,
                supportedApi = 2,
            ),
        )
        assertNull(
            PluginReaderExtensionSeam.resolveReaderAnnotations(
                records.filterNot { it.id == "js.v1" },
                hostVersion = 120,
                supportedApi = 2,
            ),
        )
    }
}
