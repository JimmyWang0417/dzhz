package com.xjtu.toolbox.harmony.build

import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.AppServices
import java.io.File
import kotlinx.serialization.json.*

internal fun launcherProfile(services: List<AppService>, app: JsonObject, module: JsonObject): JsonObject {
    require(services.size in 1..4 && services.map { it.route.id }.distinct().size == services.size)
    fun JsonObject.field(name: String) = getValue(name).jsonPrimitive.content.also { require(it.isNotBlank()) }
    return buildJsonObject {
        putJsonArray("shortcuts") {
            services.forEach { service ->
                val id = service.route.id
                require(id.matches(Regex("[a-z_]{1,32}")) && service.title.isNotBlank())
                addJsonObject {
                    put("shortcutId", "route-$id")
                    put("label", service.title)
                    put("icon", "\$media:icon")
                    putJsonArray("wants") {
                        addJsonObject {
                            put("bundleName", app.field("bundleName"))
                            put("moduleName", module.field("name"))
                            put("abilityName", module.field("mainElement"))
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
    val profile = launcherProfile(AppServices.launcherDefaults, read(args[0], "app"), read(args[1], "module"))
    File(args[2]).apply { parentFile.mkdirs(); writeText(profile.toString()) }
}
