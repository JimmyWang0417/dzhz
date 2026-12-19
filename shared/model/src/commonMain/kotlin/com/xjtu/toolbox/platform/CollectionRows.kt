package com.xjtu.toolbox.platform

import kotlinx.serialization.json.*

internal expect val usesCollectionRows: Boolean

internal fun collectionSuffix(account: String?): String =
    if (usesCollectionRows) com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)
    else com.xjtu.toolbox.account.AccountContext.suffixFor(account)

/** Collection boundaries are part of the shared persisted format. A row is a single
 * message, item, map entry or scalar. Preserve unknown fields and source ordering. */
object CollectionRows {
    enum class Format { JSON, TIMED, STRING }

    fun layout(name: String): ((String) -> Format?)? {
        return when {
            name == "jiaocai1_shelf" -> { key -> Format.JSON.takeIf { key == "rows" } }
            name.startsWith("calendar_sync_") -> { _ -> Format.STRING }
            name.startsWith("agent_index_") -> { key -> Format.JSON.takeIf { key == "index" } }
            name == "mobile_schedule_guest" || name.startsWith("mobile_schedule_account_") -> { key ->
                when {
                    key == "custom_courses" -> Format.JSON
                    com.xjtu.toolbox.lms.StoreLmsCache.isSnapshotKey(key) -> Format.TIMED
                    else -> null
                }
            }
            else -> {
                val key = when {
                    name.matches(Regex("(inbox|self_todos)(default|_[a-zA-Z0-9]+|v2_[a-zA-Z0-9_=-]+)")) -> "data"
                    name.matches(Regex("lms_due(default|_[a-zA-Z0-9]+|v2_[a-zA-Z0-9_=-]+)")) -> "lms_due_items"
                    else -> return null
                }
                { field: String -> Format.JSON.takeIf { field == key } }
            }
        }
    }

    fun split(raw: String): Map<String, String> {
        val rows = linkedMapOf<String, String>()
        fun visit(path: String, node: JsonElement) {
            when (node) {
                is JsonArray -> {
                    val used = mutableSetOf<String>()
                    val keys = node.mapIndexed { index, item ->
                        val obj = item as? JsonObject
                        val id = obj?.get("id") ?: obj?.get("ssno") ?: (obj?.get("item") as? JsonObject)?.get("id")
                        val identity = when {
                            id != null -> "id:$id"
                            obj != null && "activityId" in obj ->
                                "due:${obj["courseId"]}:${obj["activityId"]}:${obj["exam"] ?: false}"
                            item is JsonPrimitive -> "value:$item"
                            else -> "position:$index"
                        }
                        val key = if (used.add(identity)) identity else "duplicate:$index"
                        rows["$path/${JsonPrimitive(key)}"] = item.toString()
                        JsonPrimitive(key)
                    }
                    rows[path] = "a" + JsonArray(keys)
                }
                is JsonObject -> {
                    rows[path] = "m" + JsonArray(node.keys.map { JsonPrimitive(it) })
                    node.forEach { (key, value) -> visit("$path/${JsonPrimitive(key)}", value) }
                }
                else -> rows[path] = "v$node"
            }
        }
        visit("", Json.parseToJsonElement(raw))
        return rows
    }

    fun join(rows: Map<String, String>): String {
        fun read(path: String): JsonElement {
            val entry = rows.getValue(path)
            val value = Json.parseToJsonElement(entry.substring(1))
            return when (entry.first()) {
                'a' -> JsonArray(value.jsonArray.map { Json.parseToJsonElement(rows.getValue("$path/$it")) })
                'm' -> JsonObject(value.jsonArray.associate { it.jsonPrimitive.content to read("$path/$it") })
                'v' -> value
                else -> error("无法读取本地记录")
            }
        }
        return read("").toString()
    }
}
