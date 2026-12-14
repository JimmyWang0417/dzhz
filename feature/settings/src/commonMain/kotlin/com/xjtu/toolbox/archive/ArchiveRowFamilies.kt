package com.xjtu.toolbox.archive

import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 三族行数组（自建日程、下载队列、教材书架）在端内 JSON 与档案 `files/` 之间的转换与合并（docs/archive-format.md 的 files 与「导入」两节）。
 * 不碰 I/O，键值店读写在各端（`DesktopArchiveRows`、`WebArchiveRows`）；Android 走 Room，不经这里。
 */
object ArchiveRowFamilies {

    const val CUSTOM_COURSES_REL = "courses/custom_courses.json"
    const val DOWNLOAD_TASKS_REL = "media/download_tasks.json"
    const val JIAOCAI_SHELF_REL = "jiaocai/jiaocai1_shelf.json"

    /**
     * @param key 桌面 / web 键值店里存这一族的键
     * @param requiredColumns 缺了就不追加的列：`custom_courses` 端内是严格解码，缺这些字段整段都解不开
     */
    enum class Family(
        val relPath: String,
        val key: String,
        val primaryKey: String,
        val requiredColumns: List<String>,
        /** 主键是本机自增的（换设备不通用，落地时重新分配）。 */
        val autoId: Boolean,
        /** 弹窗里数这一族的行用的量词 + 名词（「新增 3 条日程」）。 */
        val label: String,
        /** 这一族整体叫什么（「日程没写进去」）。 */
        val title: String,
    ) {
        CUSTOM_COURSES(
            CUSTOM_COURSES_REL,
            "custom_courses",
            "id",
            listOf("courseName", "weekBits", "dayOfWeek", "startSection", "endSection", "termCode"),
            autoId = true,
            label = "条日程",
            title = "日程",
        ),
        DOWNLOAD_TASKS(DOWNLOAD_TASKS_REL, "rows", "id", emptyList(), autoId = true, label = "个下载任务", title = "下载任务"),
        JIAOCAI_SHELF(JIAOCAI_SHELF_REL, "rows", "ssno", emptyList(), autoId = false, label = "本书", title = "书架"),
    }

    fun of(relPath: String): Family? = Family.entries.firstOrNull { it.relPath == relPath }

    fun sort(family: Family, rows: JsonArray): JsonArray = when (family) {
        Family.CUSTOM_COURSES -> ArchiveFileRows.sortCustomCourses(rows)
        Family.DOWNLOAD_TASKS -> ArchiveFileRows.sortDownloadTasks(rows)
        Family.JIAOCAI_SHELF -> ArchiveFileRows.sortJiaocaiShelf(rows)
    }

    /** 端内 JSON → 排好序的档案行数组。没有行时返回 null（不写 `[]`，免得声称本端这一族是空表）。 */
    fun rowsForArchive(family: Family, raw: String?): String? {
        val rows = parseRows(raw) ?: return null
        if (rows.isEmpty()) return null
        return sort(family, rows).toString()
    }

    /**
     * 一行的**业务身份**：跨设备比对用它，不用本机自增的 `id`——两台设备各自建的第一条日程 id 都可能是 1。
     *
     * - 自建日程：账号 + 学期 + 课名 + 星期 + 节次 + 周次 + 创建时刻（一门课的全部定义；全相同就是同一条）；
     * - 下载队列：去掉签名的视频地址（和下载管理器认「同一个视频」同一个口径）；
     * - 教材书架：`ssno`。
     * 缺了构成身份的列 ⇒ null（这行不完整，跳过）。
     */
    fun businessKey(family: Family, row: JsonObject): String? = when (family) {
        Family.CUSTOM_COURSES -> listOf("accountId", "termCode", "courseName", "dayOfWeek", "startSection", "endSection", "weekBits", "createdAt")
            .map { row.text(it) ?: return null }.joinToString("\u0001")
        Family.DOWNLOAD_TASKS -> row.text("videoUrl")?.takeIf { it.isNotBlank() }?.let { com.xjtu.toolbox.lms.replayDownloadKey(it) }
        Family.JIAOCAI_SHELF -> row.text("ssno")?.takeIf { it.isNotBlank() }
    }

    /**
     * 按业务身份逐行比对档案与本端（[ArchiveImportMode] 的两档）：
     * - 本端没有的行 ⇒ [RowsPlan.add]（落地时本端重新分配自增主键）；
     * - 两边都有：默认档本端胜，记 [RowsPlan.unchanged]；镜像档内容不同（不看本机 `id`）⇒ [RowsPlan.replace]；
     * - 缺身份列或必填列 ⇒ [RowsPlan.skipped]。
     * 行族不做删除：一张表里混着别的账号、别的来源的行，「档案里没有」推不出「该删」。档案那段解不开 ⇒ null。
     */
    fun planRows(family: Family, localRaw: String?, archiveContent: String, mirror: Boolean): RowsPlan? {
        val archive = parseRows(archiveContent) ?: return null
        val local = (parseRows(localRaw) ?: JsonArray(emptyList())).filterIsInstance<JsonObject>()
            .mapNotNull { row -> businessKey(family, row)?.let { it to row } }.toMap()
        val add = ArrayList<JsonObject>()
        val replace = ArrayList<JsonObject>()
        val seen = HashSet<String>()
        var unchanged = 0
        var skipped = 0
        for (element in archive) {
            val row = element as? JsonObject
            val key = row?.let { businessKey(family, it) }
            if (row == null || key == null || !family.requiredColumns.all { row[it] != null }) {
                skipped++
                continue
            }
            if (!seen.add(key)) continue // 档案里自己重复的行只算一次
            val mine = local[key]
            when {
                mine == null -> add += row
                mirror && mine.withoutId(family) != row.withoutId(family) -> replace += row
                else -> unchanged++
            }
        }
        return RowsPlan(add, replace, unchanged, skipped)
    }

    /**
     * 把一次 [planRows] 的结果落进端内 JSON（桌面、web 这类键值店载体用；Android 走 Room 事务）：
     * [add] 追加并分配新的自增主键（书架没有自增主键），[replace] 按业务身份换掉本端那一行、保留本端主键。
     */
    fun applyRows(family: Family, localRaw: String?, add: List<JsonObject>, replace: List<JsonObject>): String {
        val local = (parseRows(localRaw) ?: JsonArray(emptyList())).filterIsInstance<JsonObject>().toMutableList()
        val byKey = replace.associateBy { businessKey(family, it) }
        for (i in local.indices) {
            val key = businessKey(family, local[i]) ?: continue
            val incoming = byKey[key] ?: continue
            local[i] = incoming.withId(family, local[i][family.primaryKey])
        }
        var nextId = if (family.autoId) (local.mapNotNull { it.text(family.primaryKey)?.toLongOrNull() }.maxOrNull() ?: 0L) + 1 else 0L
        for (row in add) {
            local += if (family.autoId) row.withId(family, JsonPrimitive(nextId++)) else row
        }
        return JsonArray(local).toString()
    }

    private fun parseRows(raw: String?): JsonArray? {
        if (raw.isNullOrBlank()) return null
        return runCatching { AppJson.parseToJsonElement(raw) as? JsonArray }.getOrNull()
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

    /** 比内容时不看本机主键（两台设备的自增 id 本来就不同）。 */
    private fun JsonObject.withoutId(family: Family): JsonObject =
        if (family.autoId) JsonObject(this - family.primaryKey) else this

    private fun JsonObject.withId(family: Family, id: kotlinx.serialization.json.JsonElement?): JsonObject =
        if (!family.autoId || id == null) this else JsonObject(this + (family.primaryKey to id))
}

/**
 * 一族行的导入计划：[add] 是本端没有的行（落地时重新分配主键），[replace] 是镜像档要按档案改写的行，
 * [unchanged] 两边都有、不动的行数，[skipped] 缺身份列 / 必填列跳过的行数。
 */
data class RowsPlan(
    val add: List<JsonObject>,
    val replace: List<JsonObject>,
    val unchanged: Int,
    val skipped: Int,
)
