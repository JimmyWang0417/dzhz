package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.nav.AppRoute
import java.io.File
import kotlinx.serialization.json.*

private val SHORTCUT_ROUTE_ID = Regex("[a-z_]{1,32}")

internal fun shortcutCatalog(catalog: List<AppService> = AppServices.all): List<AppService> =
    catalog.filter { it.route.id.matches(SHORTCUT_ROUTE_ID) && it.route != AppRoute.SchoolLinks }

internal data class LauncherResources(
    val profile: JsonObject,
    val labels: Map<String, String>,
    val icons: Map<String, String>,
) {
    fun writeTo(base: File) {
        val strings = buildJsonObject {
            putJsonArray("string") {
                labels.forEach { (key, title) ->
                    addJsonObject {
                        put("name", key)
                        put("value", title)
                    }
                }
            }
        }
        fun write(path: String, text: String) {
            val file = base.resolve(path)
            file.parentFile.mkdirs()
            file.writeText(text)
        }
        write("profile/shortcuts_config.json", profile.toString())
        write("element/shortcut_labels.json", strings.toString())
        icons.forEach { (key, svg) -> write("media/$key.svg", svg) }
    }
}

internal fun launcherProfile(
    defaults: List<AppService>,
    catalog: List<AppService> = defaults,
    app: JsonObject,
    module: JsonObject,
): LauncherResources {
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
    val labels = linkedMapOf<String, String>()
    val icons = linkedMapOf<String, String>()
    val profile = buildJsonObject {
        putJsonArray("shortcuts") {
            ordered.forEach { service ->
                val id = service.route.id
                require(id.matches(SHORTCUT_ROUTE_ID) && service.title.isNotBlank())
                val key = "shortcut_$id"
                labels[key] = service.title
                icons[key] = shortcutIcon(service)
                addJsonObject {
                    put("shortcutId", "route-$id")
                    put("label", "\$string:$key")
                    put("icon", "\$media:$key")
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
    return LauncherResources(profile, labels, icons)
}

fun main(args: Array<String>) {
    fun read(file: String, key: String) = Json.parseToJsonElement(File(file).readText()).jsonObject.getValue(key).jsonObject
    val resources = launcherProfile(
        defaults = AppServices.launcherDefaults,
        catalog = shortcutCatalog(AppServices.all),
        app = read(args[0], "app"),
        module = read(args[1], "module"),
    )
    resources.writeTo(File(args[2]))
}
