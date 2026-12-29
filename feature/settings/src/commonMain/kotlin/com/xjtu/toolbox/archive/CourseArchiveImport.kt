package com.xjtu.toolbox.archive

import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.MAX_SECTIONS
import com.xjtu.toolbox.settings.l10n.SettingsStrings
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
        val strings = SettingsStrings.current
        val existing = local.associateBy { row -> row.id }
        ArchiveImportPrompt.mirrorSummary(it) + strings.courseImportMirrorNote +
            replacements.joinToString("") { row ->
                val old = existing.getValue(row.id)
                val fields = buildList {
                    if (old.teacher != row.teacher) add(strings.courseImportFieldTeacher)
                    if (old.location != row.location) add(strings.courseImportFieldLocation)
                    if (old.note != row.note) add(strings.courseImportFieldNote)
                    if (old.startMinuteOfDay != row.startMinuteOfDay || old.endMinuteOfDay != row.endMinuteOfDay) add(strings.courseImportFieldTime)
                }
                strings.courseImportDiffLine(
                    term = row.termCode,
                    name = row.courseName,
                    weekday = strings.courseImportWeekday(row.dayOfWeek),
                    section = strings.courseImportSection(row.startSection),
                    fields = fields.joinToString(strings.archiveListSeparator),
                )
            }
    }
    val summary get() = SettingsStrings.current.let { strings ->
        (if (diff.quiet) strings.courseImportQuietWithReplacements(replacements.size)
            else ArchiveImportPrompt.mergeSummary(diff)) + strings.courseImportMergeNote +
            added.groupingBy { it.termCode }.eachCount().termSummary()
    }

    private fun Map<String, Int>.termSummary() =
        keys.sorted().joinToString("") { SettingsStrings.current.courseImportTermLine(it, getValue(it)) }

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
            val localRows = local.map { AppJson.encodeToJsonElement(it).jsonObject }
            val replacements = ArchiveRowFamilies.courseReplacements(localRows, plan.replace).mapNotNull { (index, row) ->
                val old = local[index]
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
