package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 三族行数组在 web 的落点：只有自建日程。浏览器没有下载队列和教材书架，
 * 那两族的条目导入时不落地，由导入结果报未落地条数。
 */
internal object WebArchiveRows {

    private val LANDED_STORES: Map<ArchiveRowFamilies.Family, String> = mapOf(
        ArchiveRowFamilies.Family.CUSTOM_COURSES to WebScheduleHost.CUSTOM_COURSE_STORE,
    )

    val landed: List<ArchiveRowFamilies.Family> = LANDED_STORES.keys.toList()

    /** 本端有落点的族；否则 null。 */
    fun of(relPath: String): ArchiveRowFamilies.Family? =
        ArchiveRowFamilies.of(relPath)?.takeIf { family -> family in LANDED_STORES }

    private fun rowStore(family: ArchiveRowFamilies.Family, storeOf: (String) -> KeyValueStore): KeyValueStore {
        val store = storeOf(LANDED_STORES.getValue(family))
        return if (family == ArchiveRowFamilies.Family.CUSTOM_COURSES) WebCourseRowsStore(store) else store
    }

    fun rowsOf(
        family: ArchiveRowFamilies.Family,
        storeOf: (String) -> KeyValueStore = { keyValueStore(it) },
    ): String? = rowStore(family, storeOf).getString(family.key)

    /** 导出：有行的族 → `files/` 条目。 */
    fun filesOf(
        storeOf: (String) -> KeyValueStore = { keyValueStore(it) },
    ): List<ArchiveFile> = landed.mapNotNull { family ->
        val content = ArchiveRowFamilies.rowsForArchive(family, rowsOf(family, storeOf)) ?: return@mapNotNull null
        ArchiveFile(suffix = "", relPath = family.relPath, content = content)
    }

    /** 导入：把算好的整段行写回（逐行比对在共享层做完了）。没有落点（或带账号后缀）返回 false。 */
    fun write(
        suffix: String,
        relPath: String,
        content: String,
        storeOf: (String) -> KeyValueStore = { keyValueStore(it) },
    ): Boolean {
        if (suffix.isNotEmpty()) return false
        val family = of(relPath) ?: return false
        rowStore(family, storeOf).putString(family.key, content)
        return true
    }

    /** 删除：移除本端有落点的整张行表。没有落点（或带账号后缀）返回 false。 */
    fun delete(
        suffix: String,
        relPath: String,
        storeOf: (String) -> KeyValueStore = { keyValueStore(it) },
    ): Boolean {
        if (suffix.isNotEmpty()) return false
        val family = of(relPath) ?: return false
        rowStore(family, storeOf).remove(family.key)
        return true
    }
}
