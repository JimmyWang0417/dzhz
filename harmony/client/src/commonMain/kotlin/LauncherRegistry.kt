package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.serialization.json.*

private val formTypes = setOf("NoticeCard", "BalanceCard", "TodoCard", "ScheduleCard", "TwoDayCard", "SmartCard", "StackCard")
private val formNumber = Regex("[0-9]{1,24}")

// Before API 20 the app cannot enumerate published forms. Persist only system instance IDs and types.
internal fun launcherRegistry(command: String): JsonObject {
    val prefs = keyValueStore("launcher_instances")
    return prefs.withFreshSnapshot {
        if (command == "registry:list") return@withFreshSnapshot buildJsonObject {
            putJsonArray("forms") {
                for (id in prefs.keys()) {
                    val type = prefs.getString(id) ?: continue
                    if (id.matches(formNumber) && type in formTypes) addJsonObject {
                        put("formId", id)
                        put("formName", type)
                    }
                }
            }
        }
        val parts = command.split(':')
        require(parts.size == 4 && parts[0] == "registry")
        val (_, action, id, type) = parts
        require(id.matches(formNumber) && type in formTypes)
        when (action) {
            "add" -> prefs.putString(id, type)
            "remove" -> if (prefs.getString(id) == type) prefs.remove(id)
            else -> error("Unknown registry action")
        }
        buildJsonObject { put("ok", true) }
    }
}
