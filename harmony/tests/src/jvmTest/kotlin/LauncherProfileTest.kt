package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import kotlinx.serialization.json.*
import kotlin.test.*

class LauncherProfileTest {
    private val app = buildJsonObject { put("bundleName", "example.app") }
    private val module = buildJsonObject { put("name", "example"); put("mainElement", "ExampleAbility") }
    private val defaults = AppServices.launcherDefaults
    private val catalog = shortcutCatalog(AppServices.all)

    @Test fun defaultsAreVisibleFirstAndRemainingCatalogIsHiddenWithoutDuplicates() {
        val resources = launcherProfile(defaults, catalog, app, module)
        val rows = resources.profile.getValue("shortcuts").jsonArray
        assertEquals(catalog.size, resources.icons.values.distinct().size)
        assertTrue(rows.size > defaults.size, "Expected catalog to emit more than 4 shortcuts")
        assertEquals(catalog.size, rows.size)

        val ids = rows.map { it.jsonObject.getValue("shortcutId").jsonPrimitive.content }
        assertEquals(ids.distinct().size, ids.size)

        val defaultIds = defaults.map { "route-${it.route.id}" }
        assertEquals(defaultIds, ids.take(defaults.size))

        rows.forEachIndexed { index, element ->
            val obj = element.jsonObject
            val visible = obj.getValue("visible").jsonPrimitive.boolean
            assertEquals(index < defaults.size, visible, "Row $index visibility mismatch")
            val want = obj.getValue("wants").jsonArray.single().jsonObject
            assertEquals("example.app", want.getValue("bundleName").jsonPrimitive.content)
            assertEquals("example", want.getValue("moduleName").jsonPrimitive.content)
            assertEquals("ExampleAbility", want.getValue("abilityName").jsonPrimitive.content)
            val uri = want.getValue("parameters").jsonObject.getValue("dzhzShortcut").jsonPrimitive.content
            val routeId = uri.removePrefix("xjtu://")
            assertEquals("route-$routeId", obj.getValue("shortcutId").jsonPrimitive.content)
            assertNotNull(appRouteOf(routeId), "Unresolvable routeId $routeId")
            val key = "shortcut_$routeId"
            assertEquals("\$string:$key", obj.getValue("label").jsonPrimitive.content)
            assertEquals(catalog.single { it.route.id == routeId }.title, resources.labels.getValue(key))
            assertEquals("\$media:$key", obj.getValue("icon").jsonPrimitive.content)
            assertTrue(resources.icons.getValue(key).contains("<svg"))
        }

        assertFalse("route-${AppRoute.SchoolLinks.id}" in ids)
        assertFalse("route-${AppRoute.Jiaocai1.id}" in ids)
        assertTrue(ids.none { it.contains("browser") })
    }

    @Test fun labelsOrderAndDestinationsComeFromCatalogAndManifest() {
        val selection = defaults.reversed().mapIndexed { i, service -> service.copy(title = "测试 $i") }
        val resources = launcherProfile(selection, selection, app, module)
        val rows = resources.profile.getValue("shortcuts").jsonArray
        assertEquals(selection.size, rows.size)
        for ((service, row) in selection.zip(rows)) {
            val key = row.jsonObject.getValue("label").jsonPrimitive.content.removePrefix("\$string:")
            assertEquals(service.title, resources.labels.getValue(key))
            assertTrue(row.jsonObject.getValue("visible").jsonPrimitive.boolean)
            val want = row.jsonObject.getValue("wants").jsonArray.single().jsonObject
            assertEquals("example.app", want.getValue("bundleName").jsonPrimitive.content)
            assertEquals("example", want.getValue("moduleName").jsonPrimitive.content)
            assertEquals("ExampleAbility", want.getValue("abilityName").jsonPrimitive.content)
            val uri = want.jsonObject.getValue("parameters").jsonObject.getValue("dzhzShortcut").jsonPrimitive.content
            assertEquals(service.route, appRouteOf(uri.removePrefix("xjtu://")))
        }
    }

    @Test fun invalidProfilesFailInsteadOfSilentlyDroppingEntries() {
        for (invalid in listOf(
            emptyList(),
            defaults.take(1) + defaults.first(),
            defaults + defaults.first(),
            listOf(defaults.first().copy(title = " ")),
            listOf(AppServices.all.single { it.route == AppRoute.Jiaocai1 }),
        )) {
            assertFailsWith<IllegalArgumentException> { launcherProfile(invalid, invalid, app, module) }
        }
        val extra = catalog.first { it.route.id !in defaults.map { d -> d.route.id } }
        assertFailsWith<IllegalArgumentException> {
            launcherProfile(defaults, defaults + extra + extra, app, module)
        }
        assertFailsWith<IllegalArgumentException> {
            launcherProfile(defaults, defaults + defaults.first(), app, module)
        }
        assertFails { launcherProfile(defaults, defaults, app, buildJsonObject {}) }
    }
}
