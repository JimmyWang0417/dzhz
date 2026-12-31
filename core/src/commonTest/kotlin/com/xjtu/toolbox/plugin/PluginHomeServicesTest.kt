package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PluginHomeServicesTest {
    private fun record(id: String, type: String = "web") = PluginRecord(
        id = id, versionCode = 1, versionName = "1",
        manifest = PluginManifest(
            id = id, name = "Name $id", versionCode = 1, type = type,
            pages = listOf(PluginPageManifest("visible"), PluginPageManifest("hidden", shortcut = false)),
        ),
    )

    @Test fun preservesOrderAndPageVisibility() {
        val items = pluginServices(
            listOf(record("web"), record("disabled").copy(enabled = false), record("broken"),
                record("script", "web-ui"), record("code", "dex")),
            broken = setOf("broken"),
        )
        assertEquals(listOf(AppRoute.PluginWeb("web"), AppRoute.Plugin("code", "visible")), items.map { it.route })
        assertEquals("Name code", items.last().title)
        assertTrue(items.all { it.pluginPage })
    }

    @Test fun capabilityFilterOnlyNarrowsTheCatalog() {
        val items = pluginServices(listOf(record("code", "dex"), record("site"), record("script", "web-ui"))) {
            it.isWeb
        }
        assertEquals(listOf(AppRoute.PluginWeb("site")), items.map { it.route })
    }

    @Test fun hidesJsEntriesWhenHostDoesNotSupportJs() {
        val records = listOf(
            record("code", "dex"),
            record("site", "web"),
            record("jsapp", "js"),
        )
        assertEquals(
            listOf(AppRoute.Plugin("code", "visible"), AppRoute.PluginWeb("site")),
            pluginServices(records, supported = { !it.isJs }).map { it.route },
        )
        assertEquals(
            listOf(
                AppRoute.Plugin("code", "visible"),
                AppRoute.PluginWeb("site"),
                AppRoute.Plugin("jsapp", "visible"),
            ),
            pluginServices(records).map { it.route },
        )
    }
}
