package com.xjtu.toolbox.archive

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.settings.l10n.SettingsStrings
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
        private val labelProvider: () -> String,
        /** 这一族整体叫什么（「日程没写进去」）。 */
        private val titleProvider: () -> String,
    ) {
        CUSTOM_COURSES(
            CUSTOM_COURSES_REL,
            "custom_courses",
            "id",
            listOf("courseName", "weekBits", "dayOfWeek", "startSection", "endSection", "termCode"),
            autoId = true,
            labelProvider = { SettingsStrings.current.archiveRowLabelCourses },
            titleProvider = { SettingsStrings.current.archiveRowTitleCourses },
        ),
        DOWNLOAD_TASKS(
            DOWNLOAD_TASKS_REL,
            "rows",
            "id",
            emptyList(),
            autoId = true,
            labelProvider = { SettingsStrings.current.archiveRowLabelDownloads },
            titleProvider = { SettingsStrings.current.archiveRowTitleDownloads },
        ),
        JIAOCAI_SHELF(
            JIAOCAI_SHELF_REL,
            "rows",
            "ssno",
            emptyList(),
            autoId = false,
            labelProvider = { SettingsStrings.current.archiveRowLabelShelf },
            titleProvider = { SettingsStrings.current.archiveRowTitleShelf },
        ),
        ;

        val label: String get() = labelProvider()
        val title: String get() = titleProvider()
    }

    fun of(relPath: String): Family? = Family.entries.firstOrNull { it.relPath == relPath }

    fun sort(family: Family, rows: JsonArray): JsonArray = when (family) {
        Family.CUSTOM_COURSES -> ArchiveFileRows.sortCustomCourses(rows)
        Family.DOWNLOAD_TASKS -> ArchiveFileRows.sortDownloadTasks(rows)
        Family.JIAOCAI_SHELF -> ArchiveFileRows.sortJiaocaiShelf(rows)
    }

    /**
     * 端内 JSON → 排好序的档案行数组。没有行时返回 null（不写 `[]`，免得声称本端这一族是空表）。
     * 有内容却解不开时原样交出去：同步读到会报错停下，不会当成行都被用户删了；导入读到会跳过这一族。
     */
    fun rowsForArchive(family: Family, raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val rows = parseRows(raw) ?: return raw
        if (rows.isEmpty()) return null
        return sort(family, rows).toString()
    }

    /**
     * 一行的**业务身份**：跨设备比对用它，不用本机自增的 `id`——两台设备各自建的第一条日程 id 都可能是 1。
     *
     * - 自建日程：账号 + 学期 + 课名 + 星期 + 节次 + 周次 + 创建时刻，有效的分钟区间也参与比对；
     * - 下载队列：去掉签名的视频地址（和下载管理器认「同一个视频」同一个口径）；
     * - 教材书架：`ssno`。
     * 缺了构成身份的列 ⇒ null（这行不完整，跳过）。
     */
    fun businessKey(family: Family, row: JsonObject): String? = when (family) {
        Family.CUSTOM_COURSES -> customCourseKey(row)
        Family.DOWNLOAD_TASKS -> row.text("videoUrl")?.takeIf { it.isNotBlank() }?.let { com.xjtu.toolbox.lms.replayDownloadKey(it) }
        Family.JIAOCAI_SHELF -> row.text("ssno")?.takeIf { it.isNotBlank() }
    }

    /** 这一行写着归哪个账号；这一族不分账号，或者没写 ⇒ null。 */
    fun ownerOf(family: Family, row: JsonObject): String? =
        if (family == Family.CUSTOM_COURSES) row.text("accountId") else null

    /** 同 [ownerOf]，手上只有 [businessKey] 时用：自建日程的业务身份以账号开头。 */
    internal fun ownerOfKey(relPath: String, businessKey: String): String? =
        if (relPath == CUSTOM_COURSES_REL) businessKey.substringBefore('\u0001') else null

    /** 分钟键启用前，WebDAV 的行基线只记录到节次。 */
    internal fun courseSectionKey(row: JsonObject): String? {
        return listOf("accountId", "termCode", "courseName", "dayOfWeek", "startSection", "endSection", "weekBits", "createdAt")
            .map { row.text(it) ?: return null }.joinToString("\u0001")
    }

    private fun customCourseKey(row: JsonObject): String? {
        val key = courseSectionKey(row) ?: return null
        // 与 CourseItem.clockMinutes 一致。旧档案缺分钟或未指定有效区间时仍用原来的节次键。
        val start = row.text("startMinuteOfDay")?.toIntOrNull() ?: return key
        val end = row.text("endMinuteOfDay")?.toIntOrNull() ?: return key
        return if (start in 0 until CourseItem.MINUTES_PER_DAY && end in (start + 1)..CourseItem.MINUTES_PER_DAY) {
            "$key\u0001$start\u0001$end"
        } else key
    }

    /** 旧读者会把同一节次键的多条不同预约压成一条。仅在确有冲突时要求升级。 */
    internal fun requiresMinuteKeys(files: List<ArchiveFile>): Boolean {
        for (file in files) {
            if (file.relPath != CUSTOM_COURSES_REL) continue
            val first = mutableMapOf<String, String>()
            for (element in parseRows(file.content).orEmpty()) {
                val row = element as? JsonObject ?: continue
                val section = courseSectionKey(row) ?: continue
                val key = customCourseKey(row) ?: continue
                if (first.getOrPut(section) { key } != key) return true
            }
        }
        return false
    }

    // 旧档缺两列，Room 和 CustomCourse 解码后则是两个 -1。残缺或非法的区间不能证明是旧档。
    private fun JsonObject.sectionOnly() =
        ("startMinuteOfDay" !in this && "endMinuteOfDay" !in this) ||
            (text("startMinuteOfDay") == "-1" && text("endMinuteOfDay") == "-1")

    /**
     * 先按完整业务键匹配。仅当同一旧键在本机和档案各指向唯一一条日程时，才允许缺分钟的一侧匹配精确时间。
     * 不能按遇见的顺序猜哪条预约属于旧行，也不能拿跨设备的自增 id 消歧。
     */
    private fun matchingRows(
        family: Family, local: List<JsonObject>, incoming: List<JsonObject>,
    ): Map<String?, List<Int>> {
        val matches = local.indices.groupBy { businessKey(family, local[it]) }.toMutableMap()
        if (family != Family.CUSTOM_COURSES || local.isEmpty()) return matches
        val localBySection = local.indices.groupBy { courseSectionKey(local[it]) }
        // 档案里完全重复的业务键也只导入一次。
        val incomingBySection = incoming.distinctBy(::customCourseKey).groupBy(::courseSectionKey)
        for ((section, rows) in incomingBySection) {
            if (section == null) continue
            val row = rows.singleOrNull() ?: continue
            val index = localBySection[section]?.singleOrNull() ?: continue
            val mine = local[index]
            val key = customCourseKey(row) ?: continue
            if (key in matches) continue
            if ((row.sectionOnly() && customCourseKey(mine) != section) ||
                (mine.sectionOnly() && key != section)) matches[key] = listOf(index)
        }
        return matches
    }

    /** 镜像补入分钟时业务键会变。按替换前的本机行下标定位，匹配失效时中止写入。 */
    fun courseReplacements(local: List<JsonObject>, replace: List<JsonObject>): Map<Int, JsonObject> {
        if (replace.isEmpty()) return emptyMap()
        val matches = matchingRows(Family.CUSTOM_COURSES, local, replace)
        return replace.associateBy { row ->
            val key = checkNotNull(customCourseKey(row))
            val index = checkNotNull(matches[key]?.singleOrNull()) { SettingsStrings.current.archiveLocalScheduleChanged }
            // 预览后本机补了精确时间，原本的节次替换不能再覆盖它。
            check(customCourseKey(local[index]) == key || local[index].sectionOnly()) { SettingsStrings.current.archiveLocalScheduleChanged }
            index
        }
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
        val local = parseRows(localRaw).orEmpty().filterIsInstance<JsonObject>()
        val matches = matchingRows(family, local, archive.filterIsInstance<JsonObject>())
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
            val candidates = matches[key]
            if (candidates == null) {
                add += row
                continue
            }
            if (mirror && family == Family.CUSTOM_COURSES && candidates.size > 1) {
                skipped++
                continue
            }
            val mine = local[candidates.last()]
            // 旧档没有提供时间，镜像也只更新其他字段，不抹掉本机已有的分钟。
            val incoming = if (mirror && family == Family.CUSTOM_COURSES && row.sectionOnly()) {
                val minutes = mine.filterKeys { it == "startMinuteOfDay" || it == "endMinuteOfDay" }
                JsonObject(row - "startMinuteOfDay" - "endMinuteOfDay" + minutes)
            } else row
            if (mirror && mine.withoutId(family) != incoming.withoutId(family)) replace += incoming
            else unchanged++
        }
        return RowsPlan(add, replace, unchanged, skipped)
    }

    /**
     * 把一次 [planRows] 的结果落进端内 JSON（桌面、web 这类键值店载体用；Android 走 Room 事务）：
     * [add] 追加并分配新的自增主键（书架没有自增主键），[replace] 按业务身份换掉本端那一行、保留本端主键。
     */
    fun applyRows(
        family: Family, localRaw: String?, add: List<JsonObject>, replace: List<JsonObject>,
        matchLegacyCourses: Boolean = true,
    ): String {
        val local = (parseRows(localRaw) ?: JsonArray(emptyList())).filterIsInstance<JsonObject>().toMutableList()
        if (matchLegacyCourses && family == Family.CUSTOM_COURSES) {
            for ((index, row) in courseReplacements(local, replace)) {
                local[index] = row.withId(family, local[index][family.primaryKey])
            }
        } else {
            val byKey = replace.associateBy { businessKey(family, it) }
            for (i in local.indices) {
                val key = businessKey(family, local[i]) ?: continue
                val incoming = byKey[key] ?: continue
                local[i] = incoming.withId(family, local[i][family.primaryKey])
            }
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
