package com.xjtu.toolbox.platform

import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeGet
import kotlinx.serialization.json.*

import kotlin.concurrent.Volatile

@Volatile
internal var usesCollectionRows: Boolean = false

/** 行存储沿用课表的无损账号键。旧的替换字符键可能属于多个账号，不能当作迁移来源。 */
fun collectionSuffix(account: String?): String =
    if (usesCollectionRows) com.xjtu.toolbox.account.AccountContext.scheduleSuffix(account)
    else com.xjtu.toolbox.account.AccountContext.suffixFor(account)

/** Collection boundaries are part of the shared persisted format. A row is a single
 * message, item, map entry or scalar. Preserve unknown fields and source ordering. */
object CollectionRows {
    enum class Format { JSON, TIMED, STRING }

    private val singleSegmentSuffix = "(?:default|_[a-zA-Z0-9_]+|v2_[a-zA-Z0-9_=-]+)"
    private val optionalScopedSuffix = "(?:default|_[a-zA-Z0-9_]+|v2_[a-zA-Z0-9_=-]+)?"
    private val friendListKey = Regex("list(?:default|_[A-Za-z0-9_]+|v2_[a-zA-Z0-9_=-]+)?")
    private val inboxOrTodoStore = Regex("(inbox|self_todos)$singleSegmentSuffix")
    private val lmsDueStore = Regex("lms_due$optionalScopedSuffix")
    private val libraryLogStore = Regex("library_log$optionalScopedSuffix")
    private val recordsStore = Regex("(?:lms_submit_log|major_history)$optionalScopedSuffix")
    private val attendanceStore = Regex("attendance_records_(?:ug|pg)$optionalScopedSuffix")
    private val agentSharesStore = Regex("agent_shares$optionalScopedSuffix")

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
            name == "feedback" || name == "feedback_demo" -> { key ->
                Format.JSON.takeIf { key == "tickets" || key == "reply_cache" || key == "public_qa" }
            }
            name == "friend_timetables" -> { key ->
                Format.JSON.takeIf { friendListKey.matches(key) }
            }
            name == "lms_downloads" -> { key -> Format.JSON.takeIf { key == "records" } }
            name.startsWith("download_history_") -> { key -> Format.JSON.takeIf { key == "exported_file_history" } }
            name.matches(inboxOrTodoStore) -> { key -> Format.JSON.takeIf { key == "data" } }
            name.matches(lmsDueStore) -> { key ->
                Format.JSON.takeIf { key == "lms_due_items" || key == "lms_due_items_v2" }
            }
            name.matches(libraryLogStore) -> { key ->
                Format.JSON.takeIf { key == "cards" || key == "marks" }
            }
            name.matches(recordsStore) -> { key -> Format.JSON.takeIf { key == "records" } }
            name.matches(attendanceStore) -> { key -> Format.JSON.takeIf { key.isNotBlank() } }
            name.matches(agentSharesStore) -> { key -> Format.JSON.takeIf { key == "materials" } }
            else -> null
        }
    }

    interface Store : KeyValueStore {
        fun supportsRows(key: String): Boolean

        /** Runs a synchronous edit. The editor is valid only inside this callback. */
        fun <T> editRows(key: String, block: Editor.() -> T): T
    }

    fun id(value: String): String = id(JsonPrimitive(value))
    fun id(value: Long): String = id(JsonPrimitive(value))
    fun id(value: JsonPrimitive): String = "id:$value"
    fun stringValue(value: String): String = "value:${JsonPrimitive(value)}"
    fun dueId(courseId: Int, activityId: Int, exam: Boolean): String =
        "due:$courseId:$activityId:$exam"

    private fun identity(item: JsonElement): String? {
        val obj = item as? JsonObject
        val id = obj?.safeGet("id") ?: obj?.safeGet("ssno") ?: (obj?.get("item") as? JsonObject)?.safeGet("id")
        return when {
            id != null -> "id:$id"
            obj != null && "activityId" in obj ->
                "due:${obj["courseId"]}:${obj["activityId"]}:${obj["exam"] ?: false}"
            obj != null && (obj["sbh"] as? JsonPrimitive)?.contentOrNull?.isNotBlank() == true ->
                "sbh:${obj["sbh"]}"
            obj != null && "date" in obj && "startTime" in obj ->
                "att:${obj["date"]}:${obj["startTime"]}:${obj["courseName"]}:${obj["location"]}"
            obj != null && "uri" in obj -> "uri:${obj["uri"]}"
            obj != null && "at" in obj -> "at:${obj["at"]}"
            obj != null && "date" in obj && "seat" in obj ->
                "card:${obj["date"]}:${obj["area"]}:${obj["seat"]}"
            obj != null && "q" in obj && "a" in obj -> "qa:${obj["q"]}"
            item is JsonPrimitive && item !is JsonNull -> "value:$item"
            else -> null
        }
    }

    private fun child(path: String, key: String) = "$path/${JsonPrimitive(key)}"
    private fun manifest(kind: Char, keys: List<String>) =
        "$kind" + JsonArray(keys.map(::JsonPrimitive))

    private fun keys(entry: String, kind: Char): List<String> {
        require(entry.first() == kind) { "Unexpected collection row type" }
        return AppJson.parseToJsonElement(entry.substring(1)).jsonArray.map { it.jsonPrimitive.content }
    }

    /** Paths contain object keys, with the empty path naming the document root. */
    class Editor internal constructor(
        private val read: (String) -> String?,
        private val write: (String, String?) -> Unit,
        private val readStamp: () -> Long?,
        private val writeStamp: (Long?) -> Unit,
    ) {
        var stamp: Long?
            get() = readStamp()
            set(value) = writeStamp(value)

        private fun address(path: List<String>) = path.fold("", ::child)

        fun get(path: List<String>): JsonElement? =
            address(path).let { p -> read(p)?.let { decode(p, it, read) } }

        fun put(path: List<String>, value: JsonElement?) {
            val target = address(path)
            val previous = read(target)
            if (previous == null && value == null) return

            if (path.isNotEmpty() && (previous == null || value == null)) {
                val parentPath = path.dropLast(1)
                val parent = address(parentPath)
                val parentKeys = read(parent)?.let { keys(it, 'm') }
                if (parentKeys == null) put(parentPath, JsonObject(emptyMap()))
                val key = path.last()
                val next = if (value == null) parentKeys.orEmpty() - key else parentKeys.orEmpty() + key
                write(parent, manifest('m', next))
            }

            val next = value?.let { split(it, target) }.orEmpty()
            if (previous != null) removeObsolete(target, previous, next)
            next.forEach { (p, row) -> write(p, row) }
        }

        private fun removeObsolete(path: String, entry: String, next: Map<String, String>) {
            when (entry.first()) {
                'm' -> keys(entry, 'm').forEach { key ->
                    val p = child(path, key)
                    removeObsolete(p, checkNotNull(read(p)), next)
                }
                'a' -> keys(entry, 'a').forEach { key ->
                    val p = child(path, key)
                    if (p !in next) write(p, null)
                }
            }
            if (path !in next) write(path, null)
        }

        private fun arrayKeys(path: String) = read(path)?.let { keys(it, 'a') }.orEmpty()

        /** Returns array row keys in persisted order, or null if the entry exists and is not an array. */
        fun rowKeys(path: List<String>): List<String>? {
            val entry = read(address(path)) ?: return emptyList()
            return if (entry.startsWith('a')) keys(entry, 'a') else null
        }

        /** Returns the last array payload without reading earlier rows. */
        fun lastRow(path: List<String>): JsonElement? {
            val p = address(path)
            val key = rowKeys(path)?.lastOrNull() ?: return null
            return AppJson.parseToJsonElement(checkNotNull(read(child(p, key))))
        }

        fun objectKeys(path: List<String>): List<String> =
            read(address(path))?.let { keys(it, 'm') }.orEmpty()

        /** Visits array payloads in persisted order inside the editor lifetime. */
        fun <T : Any> mapRows(path: List<String>, transform: (JsonElement) -> T?): List<T> {
            val p = address(path)
            return arrayKeys(p).mapNotNull { key ->
                transform(AppJson.parseToJsonElement(checkNotNull(read(child(p, key)))))
            }
        }

        fun append(path: List<String>, value: JsonElement) {
            val p = address(path)
            val entry = read(p)
            val keys = entry?.let { keys(it, 'a') }.orEmpty()
            val candidate = identity(value) ?: "position:${keys.size}"
            var index = keys.size
            var key = candidate
            while (key in keys) key = "duplicate:${index++}"
            if (entry == null) put(path, JsonArray(emptyList()))
            write(child(p, key), value.toString())
            write(p, manifest('a', keys + key))
        }

        /** Prepends a row without reading existing array payloads. Returns false if target is not an array. */
        fun prepend(path: List<String>, value: JsonElement): Boolean {
            val p = address(path)
            val entry = read(p)
            val keys = when {
                entry == null -> emptyList()
                entry.startsWith('a') -> keys(entry, 'a')
                else -> return false
            }
            val existing = keys.toHashSet()
            val candidate = identity(value) ?: "position:0"
            var index = keys.size
            var key = candidate
            while (!existing.add(key)) key = "duplicate:${index++}"
            if (entry == null) put(path, JsonArray(emptyList()))
            write(child(p, key), value.toString())
            write(p, manifest('a', listOf(key) + keys))
            return true
        }

        /** Expires matching rows, appends [value], and trims oldest rows to [limit]. Returns false if target is not an array. */
        fun appendBounded(
            path: List<String>,
            value: JsonElement,
            shouldExpire: (key: String, readValue: () -> JsonElement) -> Boolean,
            limit: Int,
        ): Boolean {
            require(limit > 0)
            val p = address(path)
            val entry = read(p)
            val keys = when {
                entry == null -> emptyList()
                entry.startsWith('a') -> keys(entry, 'a')
                else -> return false
            }
            val removed = mutableListOf<String>()
            val kept = ArrayList<String>(keys.size + 1)
            for (key in keys) {
                val rowPath = child(p, key)
                if (shouldExpire(key) { AppJson.parseToJsonElement(checkNotNull(read(rowPath))) }) {
                    removed += key
                } else {
                    kept += key
                }
            }
            val dropCount = kept.size - limit + 1
            if (dropCount > 0) {
                removed.addAll(kept.subList(0, dropCount))
                kept.subList(0, dropCount).clear()
            }
            val existing = kept.toHashSet()
            val candidate = identity(value) ?: "position:${keys.size}"
            var index = keys.size
            var newKey = candidate
            while (!existing.add(newKey)) newKey = "duplicate:${index++}"
            if (entry == null) put(path, JsonArray(emptyList()))
            for (key in removed) write(child(p, key), null)
            write(child(p, newKey), value.toString())
            kept += newKey
            write(p, manifest('a', kept))
            return true
        }

        private fun rowIdentity(value: JsonElement, expected: String): String? {
            if (!expected.startsWith("due:") || value !is JsonObject) return identity(value)
            val course = (value["courseId"] as? JsonPrimitive)?.intOrNull ?: 0
            val activity = (value["activityId"] as? JsonPrimitive)?.intOrNull ?: 0
            val exam = (value["exam"] as? JsonPrimitive)?.booleanOrNull ?: false
            return dueId(course, activity, exam)
        }

        private fun canonicalDueKey(key: String): String? {
            if (!key.startsWith("due:")) return null
            val parts = key.split(':', limit = 5)
            if (parts.size != 4) return null
            val course = parts[1].trim('"').toIntOrNull() ?: if (parts[1] == "null") 0 else return null
            val activity = parts[2].trim('"').toIntOrNull() ?: if (parts[2] == "null") 0 else return null
            val exam = parts[3].trim('"').toBooleanStrictOrNull() ?: if (parts[3] == "null") false else return null
            return dueId(course, activity, exam)
        }

        private fun matching(path: String, keys: List<String>, id: String): Sequence<Pair<String, JsonElement>> {
            val deadline = id.startsWith("due:")
            val missingActivity = deadline && id.substringBeforeLast(':').endsWith(":0")
            return keys.asSequence().filter {
                it == id || it == "id:null" || it.startsWith("duplicate:") ||
                    deadline && canonicalDueKey(it) == id ||
                    missingActivity && it.startsWith("position:")
            }.mapNotNull { key ->
                val value = AppJson.parseToJsonElement(checkNotNull(read(child(path, key))))
                (key to value).takeIf { rowIdentity(value, id) == id }
            }
        }

        fun find(path: List<String>, identity: String): List<JsonElement> {
            val p = address(path)
            return matching(p, arrayKeys(p), identity).map { it.second }.toList()
        }

        /** Updates every matching row in place. Returning null deletes the row. */
        fun update(path: List<String>, identity: String, transform: (JsonElement) -> JsonElement?) {
            val p = address(path)
            val keys = arrayKeys(p)
            val removed = HashSet<String>()
            for ((key, value) in matching(p, keys, identity)) {
                val next = transform(value)
                require(next == null || rowIdentity(next, identity) == identity) { "Row identity changed" }
                if (next == null) removed += key
                if (next != value) write(child(p, key), next?.toString())
            }
            if (removed.isNotEmpty()) write(p, manifest('a', keys.filterNot { it in removed }))
        }

        fun delete(path: List<String>, identity: String) = update(path, identity) { null }

        /** Replaces the first matching row in place, or appends a new row. */
        fun upsert(path: List<String>, value: JsonElement) {
            val id = requireNotNull(identity(value)) { "Row needs an identity" }
            val p = address(path)
            val entry = read(p)
            val keys = entry?.let { keys(it, 'a') }.orEmpty()
            val match = matching(p, keys, id).firstOrNull()
            if (match != null) {
                if (match.second != value) write(child(p, match.first), value.toString())
            } else {
                append(path, value)
            }
        }
    }

    fun split(raw: String): Map<String, String> = split(AppJson.parseToJsonElement(raw), "")

    private fun split(root: JsonElement, rootPath: String): Map<String, String> {
        val rows = linkedMapOf<String, String>()
        fun visit(path: String, node: JsonElement) {
            when (node) {
                is JsonArray -> {
                    val used = mutableSetOf<String>()
                    val keys = node.mapIndexed { index, item ->
                        val id = identity(item) ?: "position:$index"
                        val key = if (used.add(id)) id else "duplicate:$index"
                        rows[child(path, key)] = item.toString()
                        key
                    }
                    rows[path] = manifest('a', keys)
                }
                is JsonObject -> {
                    rows[path] = manifest('m', node.keys.toList())
                    node.forEach { (key, value) -> visit(child(path, key), value) }
                }
                else -> rows[path] = "v$node"
            }
        }
        visit(rootPath, root)
        return rows
    }

    private fun decode(path: String, entry: String, read: (String) -> String?): JsonElement =
        when (entry.first()) {
            'a' -> JsonArray(keys(entry, 'a').map { AppJson.parseToJsonElement(checkNotNull(read(child(path, it)))) })
            'm' -> JsonObject(keys(entry, 'm').associateWith {
                val p = child(path, it)
                decode(p, checkNotNull(read(p)), read)
            })
            'v' -> AppJson.parseToJsonElement(entry.substring(1))
            else -> error("无法读取本地记录")
        }

    fun join(rows: Map<String, String>): String = decode("", rows.getValue(""), rows::get).toString()
}


internal fun KeyValueStore.rowEditorFor(key: String): CollectionRows.Store? =
    (this as? CollectionRows.Store)?.takeIf { it.supportsRows(key) }
