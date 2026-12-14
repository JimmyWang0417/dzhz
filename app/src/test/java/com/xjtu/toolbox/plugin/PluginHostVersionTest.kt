package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.plugin.api.PluginApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PluginHostVersionTest {
    @Test
    fun `requirement is measured against the running host`() {
        assertNull(manifest(minAppVersionCode = 0).hostVersionError())
        assertNull(manifest(minAppVersionCode = BuildConfig.VERSION_CODE).hostVersionError())
        assertNotNull(manifest(minAppVersionCode = BuildConfig.VERSION_CODE + 1).hostVersionError())
    }

    @Test
    fun `tools from a plugin that needs a newer host are not offered`() {
        assertEquals(0, listOf(record(BuildConfig.VERSION_CODE + 1)).registeredTools().count())
        assertEquals(1, listOf(record(BuildConfig.VERSION_CODE)).registeredTools().count())
    }

    private fun manifest(minAppVersionCode: Int) = PluginManifest(
        id = "a.b",
        name = "Plugin",
        versionCode = 1,
        apiVersion = PluginApi.VERSION,
        minAppVersionCode = minAppVersionCode,
        tools = listOf(tool()),
    )

    private fun record(minAppVersionCode: Int) = PluginRecord(
        id = "a.b",
        versionCode = 1,
        versionName = "1.0",
        toolsEnabled = true,
        manifest = manifest(minAppVersionCode),
    )

    private fun tool(): PluginToolManifest {
        val definition = Json.parseToJsonElement(
            """{"type":"function","function":{"name":"echo","description":"echo"}}""",
        ).jsonObject
        return PluginToolManifest("echo", definition)
    }
}
