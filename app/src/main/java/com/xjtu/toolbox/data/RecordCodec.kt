package com.xjtu.toolbox.data

import com.xjtu.toolbox.feedback.FeedbackStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** 只接管指定的集合。账号后缀留在完整的 store / key 里，不能从当前账号反推。 */
internal object RecordCodec {
    private const val CHUNK_SIZE = 64 * 1024
    private val inboxLists = setOf(
        "messages", "read", "seenTodos", "ignored", "finished", "off", "bubbled", "cleared", "pinned",
    )

    private fun isList(family: String, field: String) = if (family == "inbox") field in inboxLists else field == "records"

    private val scoped = Regex(
        "(library_log|inbox|self_todos|agent_sessions|agent_shares|lms_submit_log|attendance_records_ug|" +
            "attendance_records_pg|lms_due|major_history)(?:default|_[A-Za-z0-9_]+|v2_[A-Za-z0-9_=-]+)?",
    )
    private val calendarSyncStore = Regex("calendar_sync_[A-Za-z0-9_=-]+")
    private val friendList = Regex("list(?:default|_[A-Za-z0-9_]+|v2_[A-Za-z0-9_=-]+)?")

    private fun family(store: String): String? = when (store) {
        "feedback", "feedback_demo" -> "feedback"
        "friend_timetables", "lms_downloads" -> store
        else -> when {
            calendarSyncStore.matches(store) -> "calendar_sync"
            else -> scoped.matchEntire(store)?.groupValues?.get(1)
        }
    }

    fun handlesStore(store: String) = family(store) != null

    fun handles(store: String, key: String): Boolean = when (family(store)) {
        "library_log" -> key == "cards" || key == "marks"
        "inbox", "self_todos" -> key == "data"
        "feedback" -> key == "tickets" || key == "reply_cache" || key == "public_qa"
        "agent_sessions" -> key == "index.json"
        "agent_shares" -> key == "materials"
        "lms_submit_log", "major_history", "lms_downloads" -> key == "records"
        "friend_timetables" -> friendList.matches(key)
        "attendance_records_pg", "attendance_records_ug", "calendar_sync" -> key.isNotBlank()
        "lms_due" -> key == "lms_due_items" || key == "lms_due_items_v2"
        else -> false
    }

    private fun JsonObject.text(name: String) = (get(name) as? JsonPrimitive)?.content.orEmpty()

    private fun identity(family: String, key: String, group: String, value: JsonElement): String {
        if (value is JsonPrimitive) return value.content
        val item = value as? JsonObject ?: return ""
        return when (family) {
            "library_log" -> if (key == "cards") {
                listOf("date", "area", "seat").joinToString("|") { item.text(it) }
            } else item.text("at")
            "major_history" -> item.text("at")
            "lms_downloads" -> item.text("uri")
            "lms_due" -> listOf(
                item.text("courseId").ifEmpty { "0" },
                item.text("activityId").ifEmpty { "0" },
                item.text("exam").ifEmpty { "false" },
            ).joinToString("|")
            "attendance_records_ug", "attendance_records_pg" -> item.text("sbh").ifBlank {
                listOf("date", "startTime", "courseName", "location").joinToString("|") { item.text(it) }
            }
            "inbox" -> if (group == "finished") (item["item"] as? JsonObject)?.text("id").orEmpty() else item.text("id")
            "feedback" -> if (key == "public_qa") item.text("q") else item.text("id")
            else -> item.text("id")
        }
    }

    // 数组可能有重复业务键（同毫秒、老数据缺 id 等），不得让后者覆盖前者。
    private class Rows {
        val parts = mutableListOf<RecordPart>()
        private val occurrences = mutableMapOf<Pair<String, String>, Int>()

        fun add(group: String, key: String, payload: String, timestamp: Long? = null) {
            // 超长键及控制字符不直接用作 SQLite 主键。
            require(group.length <= 1024 && key.length <= 4096 && '\u0000' !in group && '\u0000' !in key)
            val n = occurrences.getOrDefault(group to key, 0)
            occurrences[group to key] = n + 1
            val id = if (n == 0 && !key.startsWith("#")) key else "#$n:$key"
            var start = 0
            do {
                // 给 CursorWindow 留出余量，拆分时不切开 UTF-16 代理对。
                var end = minOf(start + CHUNK_SIZE, payload.length)
                if (end < payload.length && payload[end - 1].isHighSurrogate()) end--
                val part = if (start == 0) {
                    RecordPart(group, id, parts.size, payload.substring(start, end), timestamp?.takeIf { end == payload.length })
                } else {
                    RecordPart("+", parts.size.toString(), parts.size, payload.substring(start, end))
                }
                parts.add(part)
                start = end
            } while (start < payload.length)
        }
    }

    private fun isMap(family: String, key: String) = family == "lms_submit_log" || key == "reply_cache"

    fun split(store: String, key: String, raw: String): List<RecordPart> {
        require(handles(store, key))
        val family = requireNotNull(family(store))
        if (family == "calendar_sync") {
            return Rows().apply { add("str", "", raw) }.parts
        }
        val rows = Rows()
        fun list(group: String, array: JsonArray) {
            for (item in array) {
                val id = identity(family, key, group, item).takeIf { it.length <= 4096 && '\u0000' !in it }.orEmpty()
                val at = if (family == "library_log" && key == "marks" && item is JsonObject) id.toLongOrNull() else null
                val rating = key == "tickets" && item is JsonObject &&
                    item.text("category").trim().startsWith(FeedbackStore.VERSION_RATING)
                rows.add(if (rating) "rating" else group, id, item.toString(), at)
            }
        }
        fun map(group: String, obj: JsonObject) {
            for ((id, item) in obj) rows.add(group, id, item.toString())
        }
        try {
            val root = Json.parseToJsonElement(raw)
            when {
                isMap(family, key) -> map("map", root.jsonObject)
                family == "inbox" || family.startsWith("attendance_records_") -> {
                    // 保留空分类、缺省字段、刷新时间、偏好及未知字段。每个集合留下一个空容器。
                    val meta = root.jsonObject.mapValues { (name, field) ->
                        when {
                            field is JsonArray && isList(family, name) -> {
                                list(name, field)
                                JsonArray(emptyList())
                            }
                            name == "todos" && field is JsonObject -> JsonObject(field.mapValues { (category, items) ->
                                list("todos/$category", items.jsonArray)
                                JsonArray(emptyList())
                            })
                            field is JsonObject && (name == "readAt" || name == "importance") -> {
                                map(name, field)
                                JsonObject(emptyMap())
                            }
                            else -> field
                        }
                    }
                    rows.add("meta", "", JsonObject(meta).toString())
                }
                else -> list("list", root.jsonArray)
            }
        } catch (_: IllegalArgumentException) {
            // 坏档或不认识的旧格式原样保留，仍由原来的业务解码器决定如何处理。
            return Rows().apply { add("raw", "", raw) }.parts
        }
        return rows.parts
    }

    private fun combine(parts: List<RecordPart>): List<RecordPart> {
        if (parts.none { it.group == "+" }) return parts
        return buildList {
            var i = 0
            while (i < parts.size) {
                val head = parts[i++]
                check(head.group != "+")
                val payload = buildString {
                    append(head.payload)
                    while (i < parts.size && parts[i].group == "+") append(parts[i++].payload)
                }
                add(head.copy(payload = payload))
            }
        }
    }

    fun join(store: String, key: String, parts: List<RecordPart>): String {
        require(handles(store, key))
        val rows = combine(parts)
        if (rows.firstOrNull()?.group == "raw" || rows.firstOrNull()?.group == "str") return rows.single().payload
        val family = requireNotNull(family(store))
        // 顶层数组和映射的 payload 已是独立的 JSON 值，直接拼回，避免再次解析全部记录。
        if (isMap(family, key)) return rows.joinToString(",", "{", "}") {
            JsonPrimitive(it.id.removePrefix("#0:")).toString() + ":" + it.payload
        }
        if (family != "inbox" && !family.startsWith("attendance_records_")) {
            return rows.joinToString(",", "[", "]") { it.payload }
        }

        val groups = rows.groupBy { it.group }
        fun list(group: String) = JsonArray(groups[group].orEmpty().map { Json.parseToJsonElement(it.payload) })
        fun map(group: String) = JsonObject(groups[group].orEmpty().associate {
            it.id.removePrefix("#0:") to Json.parseToJsonElement(it.payload)
        })
        val meta = Json.parseToJsonElement(groups.getValue("meta").single().payload).jsonObject
        return JsonObject(meta.mapValues { (name, field) ->
            when {
                field is JsonArray && isList(family, name) -> list(name)
                name == "todos" && field is JsonObject -> JsonObject(field.mapValues { list("todos/${it.key}") })
                field is JsonObject && (name == "readAt" || name == "importance") -> map(name)
                else -> field
            }
        }).toString()
    }
}
