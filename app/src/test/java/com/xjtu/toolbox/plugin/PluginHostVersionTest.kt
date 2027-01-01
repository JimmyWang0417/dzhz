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
    fun signedManifestAndInstalledToolsOnlyAcceptCapabilitiesOfTheSelectedRuntime() {
        val dex = manifest(0).copy(
            requiredCapabilities = listOf("cap.back_handler", "core.pkg_file"),
            optionalCapabilities = listOf("cap.custom_schedule_draft"),
        )
        assertNull(dex.requiredCapabilityError())
        assertNotNull(dex.copy(type = "web").requiredCapabilityError())
        val incompatible = dex.copy(requiredCapabilities = listOf("cap.agent_handoff"))
        assertNotNull(incompatible.requiredCapabilityError())
        assertEquals(0, listOf(record(0).copy(manifest = incompatible)).registeredTools().count())
        assertEquals(1, listOf(record(0).copy(manifest = dex)).registeredTools().count())
    }

    @Test
    fun existingRecordsStayVisibleWithoutActivatingUnavailableCapabilities() {
        val legacy = record(0)
        assertEquals(legacy, legacy.forAndroidHost())
        val old = legacy.copy(
            manifest = legacy.manifest.copy(requiredCapabilities = listOf("cap.custom_schedule_draft")),
            grantedCapabilities = listOf("core.ui", "cap.custom_schedule_draft"),
        )
        assertEquals(old.copy(enabled = false, grantedCapabilities = listOf("core.ui")), old.forAndroidHost())
        val optional = legacy.copy(
            manifest = legacy.manifest.copy(optionalCapabilities = listOf("cap.agent_handoff")),
            grantedCapabilities = listOf("cap.agent_handoff"),
        )
        assertEquals(optional.copy(grantedCapabilities = emptyList()), optional.forAndroidHost())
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
