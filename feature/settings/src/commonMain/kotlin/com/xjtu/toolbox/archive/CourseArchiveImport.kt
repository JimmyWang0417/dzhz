package com.xjtu.toolbox.archive

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.*

/** Only the active account's local custom events. No calendar IDs, deletion or remote writes. */
class CourseArchiveImport private constructor(
    private val account: String,
    private val local: List<CustomCourse>,
    private val added: List<CustomCourse>,
    private val replacements: List<CustomCourse>,
    val diff: ArchiveImportDiff,
) {
    val mirrorDiff = replacements.takeIf { it.isNotEmpty() }?.let {
        val row = diff.rows.single()
        ArchiveImportDiff(rows = listOf(row.copy(replaced = it.size, unchanged = row.unchanged - it.size)))
    }
    val mirrorSummary get() = mirrorDiff?.let {
        val existing = local.associateBy { row -> row.id }
        ArchiveImportPrompt.mirrorSummary(it) + "\n仅更新当前账号匹配的日程，保留本机编号和其他日程。不修改系统日历。" +
            replacements.joinToString("") { row ->
                val old = existing.getValue(row.id)
                val fields = buildList {
                    if (old.teacher != row.teacher) add("教师")
                    if (old.location != row.location) add("地点")
                    if (old.note != row.note) add("备注")
                    if (old.startMinuteOfDay != row.startMinuteOfDay || old.endMinuteOfDay != row.endMinuteOfDay) add("时间")
                }
                "\n${row.termCode} · ${row.courseName} · 周${row.dayOfWeek} 第${row.startSection}节（${fields.joinToString("、")}）"
            }
    }
    val summary get() = (if (diff.quiet) "没有可新增的日程，备份中有 ${replacements.size} 条日程与本机内容不同。"
        else ArchiveImportPrompt.mergeSummary(diff)) + "\n仅导入当前账号的应用内日程。" +
        added.groupingBy { it.termCode }.eachCount().termSummary()

    private fun Map<String, Int>.termSummary() =
        keys.sorted().joinToString("") { "\n$it · ${getValue(it)} 条" }

    suspend fun applyTo(store: KeyValueCustomCourseStore, current: () -> Boolean) =
        store.appendIfUnchanged(account, local, added, current)

    suspend fun replaceMatching(store: KeyValueCustomCourseStore, current: () -> Boolean) {
        check(mirrorDiff != null)
        store.importIfUnchanged(account, local, added, replacements, current)
    }

    companion object {
        private val family = ArchiveRowFamilies.Family.CUSTOM_COURSES
        private val path = ArchivePaths.filePath("", family.relPath)
        val paths = setOf("manifest.json", path)
        private val rowJson = Json { ignoreUnknownKeys = true }
        private val term = Regex("[0-9]{4}-[0-9]{4}-[0-9]{1,2}")

        suspend fun preview(entries: Map<String, String>, account: String, store: KeyValueCustomCourseStore): CourseArchiveImport? {
            require(account.isNotBlank())
            val inspected = StoreArchive.inspect(archiveSourceOf(entries.filterKeys { it in paths }))
            require(inspected is ArchiveInspection.Ok)
            require((family.relPath in inspected.manifest.files) == (path in entries))
            val body = entries[path] ?: return null
            if (inspected.manifest.accounts.none { it.accountId == account }) return null
            val mine = AppJson.parseToJsonElement(body).jsonArray.filterIsInstance<JsonObject>()
                .filter { it["accountId"] == JsonPrimitive(account) }
            // Validate before deduplicating so an invalid row cannot hide a later valid one.
            // Canonical typed values also prevent alternate number spellings bypassing the business key.
            val valid = mine.mapNotNull { row ->
                if (ArchiveRowFamilies.businessKey(family, row) == null) return@mapNotNull null
                val course = runCatching {
                    rowJson.decodeFromJsonElement<CustomCourse>(JsonObject(row - "id"))
                }.getOrNull() ?: return@mapNotNull null
                course.takeIf {
                    it.accountId == account && it.courseName.isNotBlank() && '\u0001' !in it.courseName &&
                        term.matches(it.termCode) && it.dayOfWeek in 1..7 &&
                        it.startSection in 1..MAX_SECTIONS && it.endSection in it.startSection..MAX_SECTIONS &&
                        it.weekBits.length <= 62 && '1' in it.weekBits && it.weekBits.all { bit -> bit == '0' || bit == '1' } &&
                        ((it.startMinuteOfDay == -1 && it.endMinuteOfDay == -1) ||
                            (it.startMinuteOfDay in 0..1439 && it.endMinuteOfDay in (it.startMinuteOfDay + 1)..1440))
                }
            }
            if (valid.isEmpty()) return null
            val local = store.snapshotForAppend(account)
            val plan = requireNotNull(ArchiveRowFamilies.planRows(
                family, AppJson.encodeToString(local), AppJson.encodeToString(valid), mirror = true,
            ))
            val added = plan.add.map { AppJson.decodeFromJsonElement<CustomCourse>(it) }
            // Ambiguous legacy identities cannot safely select a local row to replace.
            val byKey = if (plan.replace.isEmpty()) emptyMap() else local.groupBy { ArchiveRowFamilies.businessKey(family, AppJson.encodeToJsonElement(it).jsonObject) }
            val replacements = plan.replace.mapNotNull { row ->
                val old = byKey[ArchiveRowFamilies.businessKey(family, row)]?.singleOrNull() ?: return@mapNotNull null
                if (old.id <= 0) return@mapNotNull null
                AppJson.decodeFromJsonElement<CustomCourse>(row).copy(id = old.id)
            }
            if (added.isEmpty() && replacements.isEmpty()) return null
            val skipped = mine.size - valid.size + plan.skipped + plan.replace.size - replacements.size
            val change = RowFamilyChange(family, added.size, 0, plan.unchanged + replacements.size, skipped)
            return CourseArchiveImport(account, local, added, replacements, ArchiveImportDiff(rows = listOf(change)))
        }
    }
}
