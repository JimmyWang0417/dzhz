package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import java.io.File
import kotlinx.serialization.json.*

private val SHORTCUT_ROUTE_ID = Regex("[a-z_]{1,32}")

internal fun shortcutCatalog(catalog: List<AppService> = AppServices.all): List<AppService> =
    catalog.filter { it.route.id.matches(SHORTCUT_ROUTE_ID) && it.route != AppRoute.SchoolLinks }

internal fun launcherProfile(
    defaults: List<AppService>,
    catalog: List<AppService> = defaults,
    app: JsonObject,
    module: JsonObject,
): JsonObject {
    require(defaults.size in 1..4)
    val defaultIds = defaults.map { it.route.id }
    require(defaultIds.distinct().size == defaults.size)
    val catalogIds = catalog.map { it.route.id }
    require(catalogIds.distinct().size == catalog.size)
    val defaultSet = defaultIds.toSet()
    val ordered = defaults + catalog.filter { it.route.id !in defaultSet }
    require(ordered.map { it.route.id }.distinct().size == ordered.size)
    fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content.also { require(it.isNotBlank()) }
    val bundleName = app.field("bundleName")
    val moduleName = module.field("name")
    val abilityName = module.field("mainElement")
    return buildJsonObject {
        putJsonArray("shortcuts") {
            ordered.forEach { service ->
                val id = service.route.id
                require(id.matches(SHORTCUT_ROUTE_ID) && service.title.isNotBlank())
                addJsonObject {
                    put("shortcutId", "route-$id")
                    put("label", service.title)
                    put("icon", "\$media:icon")
                    put("visible", id in defaultSet)
                    putJsonArray("wants") {
                        addJsonObject {
                            put("bundleName", bundleName)
                            put("moduleName", moduleName)
                            put("abilityName", abilityName)
                            putJsonObject("parameters") { put("dzhzShortcut", "xjtu://$id") }
                        }
                    }
                }
            }
        }
    }
}

fun main(args: Array<String>) {
    fun read(file: String, key: String) = Json.parseToJsonElement(File(file).readText()).jsonObject.getValue(key).jsonObject
    val profile = launcherProfile(
        defaults = AppServices.launcherDefaults,
        catalog = shortcutCatalog(AppServices.all),
        app = read(args[0], "app"),
        module = read(args[1], "module"),
    )
    File(args[2]).apply { parentFile.mkdirs(); writeText(profile.toString()) }
}
