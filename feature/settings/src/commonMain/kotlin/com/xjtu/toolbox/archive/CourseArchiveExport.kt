package com.xjtu.toolbox.archive

import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray

/** Single-account file family only. Never include a partial settings store in a mirrorable archive. */
object CourseArchiveExport {
    suspend fun prepare(
        account: String, type: String, platform: String, version: String,
        store: KeyValueCustomCourseStore, current: () -> Boolean,
    ): ByteArray? {
        require(account.isNotBlank())
        if (!current()) return null
        val rows = store.snapshotForAppend(account)
        if (!current() || rows.isEmpty()) return null
        val content = ArchiveFileRows.sortCustomCourses(AppJson.encodeToJsonElement(rows).jsonArray)
        val files = StoreArchive.export(
            accounts = listOf(ArchiveAccount(account, ArchiveNames.suffixFor(account), type, 0L)),
            createdBy = platform, appVersion = version, stores = emptyList(),
            files = listOf(ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, content.toString())),
        )
        return StoredArchiveZip.encode(files).takeIf { current() }
    }
}
