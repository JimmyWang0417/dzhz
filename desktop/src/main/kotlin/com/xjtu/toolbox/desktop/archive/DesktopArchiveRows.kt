package com.xjtu.toolbox.desktop.archive

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.desktop.DesktopScheduleHost
import com.xjtu.toolbox.desktop.accountScopedStoreName
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.desktop.media.DesktopDownloadTaskStore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 三族行数组在桌面的落点：各是一个键值店。自建日程店名不带账号后缀；下载队列和教材书架带，
 * 归属不明的旧名文件保留，但不作为当前账号导入或导出的数据。
 */
internal object DesktopArchiveRows {

    fun storeName(
        family: ArchiveRowFamilies.Family,
        accountId: String? = AccountContext.activeAccountId,
    ): String = when (family) {
        ArchiveRowFamilies.Family.CUSTOM_COURSES -> DesktopScheduleHost.CUSTOM_COURSE_STORE
        ArchiveRowFamilies.Family.DOWNLOAD_TASKS ->
            accountScopedStoreName(DesktopDownloadTaskStore.STORE_NAME, accountId)
        ArchiveRowFamilies.Family.JIAOCAI_SHELF ->
            accountScopedStoreName(DesktopJiaocai1ShelfStore.STORE_NAME, accountId)
    }

    fun rowsOf(
        family: ArchiveRowFamilies.Family,
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
    ): String? = storeOf(storeName(family, accountId)).getString(family.key)

    /** 导出：有行的族 → `files/` 条目；教材书架汇总所有已知账号，避免切到空账号后误删他账号书架。 */
    fun filesOf(
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
        knownAccountIds: List<String> = emptyList(),
    ): List<ArchiveFile> = ArchiveRowFamilies.Family.entries.mapNotNull { family ->
        val raw = if (family == ArchiveRowFamilies.Family.JIAOCAI_SHELF) {
            mergedJiaocaiShelfRows(storeOf, accountId, knownAccountIds)
        } else {
            rowsOf(family, storeOf, accountId)
        }
        val content = ArchiveRowFamilies.rowsForArchive(family, raw) ?: return@mapNotNull null
        ArchiveFile(suffix = "", relPath = family.relPath, content = content)
    }

    private fun mergedJiaocaiShelfRows(
        storeOf: (String) -> KeyValueStore,
        activeAccountId: String?,
        knownAccountIds: List<String>,
    ): String? {
        val targetAccounts = buildList<String?> {
            add(activeAccountId)
            knownAccountIds.filter { it.isNotBlank() }.forEach(::add)
        }.distinct()
        val merged = linkedMapOf<String, JsonObject>()
        for (id in targetAccounts) {
            val raw = rowsOf(ArchiveRowFamilies.Family.JIAOCAI_SHELF, storeOf, id) ?: continue
            // 解不开就原样交出去，由同步报错停下；跳过的话，这个账号的书会被当成都删了
            val arr = runCatching { AppJson.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return raw
            for (elem in arr) {
                val obj = elem as? JsonObject ?: continue
                val ssno = (obj["ssno"] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content
                    ?.takeIf { it.isNotBlank() } ?: continue
                val existing = merged[ssno]
                if (existing == null) {
                    merged[ssno] = obj
                } else {
                    val incomingReadAt = (obj["lastReadAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                    val existingReadAt = (existing["lastReadAt"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L
                    if (incomingReadAt > existingReadAt) {
                        merged[ssno] = obj
                    }
                }
            }
        }
        return if (merged.isEmpty()) null else JsonArray(merged.values.toList()).toString()
    }

    /**
     * 导入：把算好的整段行写回（逐行比对在共享层 [ArchiveRowFamilies.planRows] 做完了）。
     * 不是这三族（或带账号后缀，这三族只在 `global/`）返回 false，交给调用方。
     */
    fun write(
        suffix: String,
        relPath: String,
        content: String,
        storeOf: (String) -> KeyValueStore = { secureKeyValueStore(it) },
        accountId: String? = AccountContext.activeAccountId,
    ): Boolean {
        if (suffix.isNotEmpty()) return false
        val family = ArchiveRowFamilies.of(relPath) ?: return false
        storeOf(storeName(family, accountId)).putString(family.key, content)
        return true
    }
}
