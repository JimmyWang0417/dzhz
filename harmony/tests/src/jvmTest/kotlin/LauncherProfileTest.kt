package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.appRouteOf
import kotlinx.serialization.json.*
import kotlin.test.*

class LauncherProfileTest {
    private val app = buildJsonObject { put("bundleName", "example.app") }
    private val module = buildJsonObject { put("name", "example"); put("mainElement", "ExampleAbility") }
    private val defaults = AppServices.launcherDefaults

    @Test fun labelsOrderAndDestinationsComeFromCatalogAndManifest() {
        val selection = defaults.reversed().mapIndexed { i, service -> service.copy(title = "测试 $i") }
        val rows = launcherProfile(selection, app, module).getValue("shortcuts").jsonArray
        assertEquals(selection.size, rows.size)
        for ((service, row) in selection.zip(rows)) {
            assertEquals(service.title, row.jsonObject.getValue("label").jsonPrimitive.content)
            val want = row.jsonObject.getValue("wants").jsonArray.single().jsonObject
            assertEquals("example.app", want.getValue("bundleName").jsonPrimitive.content)
            assertEquals("example", want.getValue("moduleName").jsonPrimitive.content)
            assertEquals("ExampleAbility", want.getValue("abilityName").jsonPrimitive.content)
            val uri = want.getValue("parameters").jsonObject.getValue("dzhzShortcut").jsonPrimitive.content
            assertEquals(service.route, appRouteOf(uri.removePrefix("xjtu://")))
        }
    }

    @Test fun invalidProfilesFailInsteadOfSilentlyDroppingEntries() {
        for (invalid in listOf(emptyList(), defaults.take(1) + defaults.first(), defaults + defaults.first(),
            listOf(defaults.first().copy(title = " ")))) {
            assertFailsWith<IllegalArgumentException> { launcherProfile(invalid, app, module) }
        }
        assertFails { launcherProfile(defaults, app, buildJsonObject {}) }
    }
}
