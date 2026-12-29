package com.xjtu.toolbox.ios

import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.ios.l10n.IosStrings

/**
 * 导入和同步往本机写的落点。只写普通存储和对话文件，钥匙串一个字都不碰。
 *
 * [accountId] 决定书架写到谁名下；[isCurrent] 每写一笔之前问一次，账号换了就停下。
 */
internal class IosArchiveTarget(
    private val accountId: String?,
    private val suffixes: List<String>,
    private val isCurrent: () -> Boolean,
    private val currentAccount: () -> String?,
) : ArchiveImportTarget {

    private fun checkCurrent() = check(isCurrent()) { IosStrings.current.commonAccountSwitchedStop }

    override fun rowAccountPartition(): String = currentAccount().orEmpty()

    /** 只认名单里的存储，返回去掉账号后缀的名字。名字来自存档内容，不能只信前面按路径筛过。 */
    private fun baseOf(rawName: String): String {
        IosArchiveRules.requireWritable(rawName)
        val base = ArchiveNames.split(listOf(rawName), suffixes).single().base
        require(IosArchiveRules.acceptsStore(base)) { IosStrings.current.archiveWriteForbidden(rawName) }
        return base
    }

    override fun readStore(rawName: String): StoreSnapshot? = IosArchiveSnapshot.store(rawName, baseOf(rawName))

    /** iOS 不记每个键的写入时间，[at] 不留：存下来以后改设置时它不会跟着更新，反而让旧值赢。 */
    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
        checkCurrent()
        baseOf(rawName)
        val store = keyValueStore(rawName)
        when (value) {
            is StoreValue.S -> store.putStringDurably(key, value.v)
            is StoreValue.B -> store.putStringDurably(key, value.v.toString())
            is StoreValue.I -> store.putStringDurably(key, value.v.toString())
            is StoreValue.L -> store.putStringDurably(key, value.v.toString())
            is StoreValue.F -> store.putStringDurably(key, value.v.toString())
            is StoreValue.SetValue -> store.putStringSet(key, value.v.toSet())
        }
    }

    override fun removeKey(rawName: String, key: String): Boolean {
        checkCurrent()
        baseOf(rawName)
        keyValueStore(rawName).putStringDurably(key, null)
        return true
    }

    override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? = when {
        !IosArchiveRules.acceptsFile(suffix, relPath) -> null
        // 本机的键要带学号，存档里的名字不带
        ArchiveScoreReport.isFamily(relPath) ->
            ArchiveScoreReport.studentIdOf(suffix, accountId)?.let(ArchiveScoreReport::endRelPath)
        else -> relPath
    }

    override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? =
        if (ArchiveScoreReport.isFamily(relPath)) ArchiveScoreReport.toCanonical(content, iosNowMs()) else content

    override fun readFile(suffix: String, relPath: String): String? {
        rowFamily(suffix, relPath)?.let { return IosArchiveRows.read(it, accountId) }
        cacheEntry(suffix, relPath)?.let { (store, key) -> return store.getString(key) }
        return sessionName(relPath)?.let { IosAgentSessionFiles.read(suffix, it) }
    }

    override fun putFile(suffix: String, relPath: String, content: String) {
        checkCurrent()
        val family = rowFamily(suffix, relPath)
        val cache = cacheEntry(suffix, relPath)
        val session = sessionName(relPath)
        when {
            family != null -> IosArchiveRows.write(family, accountId, content)
            cache != null -> {
                val (store, key) = cache
                store.putStringDurably(key, content)
                // 没有时间的缓存会被当成不存在
                if (!ArchiveScoreReport.isFamily(relPath)) {
                    store.putStringDurably(key + ArchiveCodec.WRITTEN_AT_SUFFIX, iosNowMs().toString())
                }
            }
            session != null -> IosAgentSessionFiles.write(suffix, session, content)
            else -> error(IosStrings.current.archiveUnsupportedPath(relPath))
        }
    }

    /** 替换本机时只清多出来的对话；课表和成绩是缓存，多一份无妨。 */
    override fun listFiles(suffix: String, family: String): List<String> =
        if (family != IOS_AGENT_SESSIONS) emptyList()
        else IosAgentSessionFiles.names(suffix).map { "$IOS_AGENT_SESSIONS/$it" }

    override fun removeFile(suffix: String, relPath: String): Boolean {
        checkCurrent()
        cacheEntry(suffix, relPath)?.let { (store, key) ->
            store.putStringDurably(key, null)
            store.putStringDurably(key + ArchiveCodec.WRITTEN_AT_SUFFIX, null)
            return true
        }
        return sessionName(relPath)?.let { IosAgentSessionFiles.remove(suffix, it) } == true
    }

    override fun supportsRowFamily(relPath: String): Boolean =
        ArchiveRowFamilies.of(relPath)?.let(IosArchiveRows::supports) == true

    override fun deleteRowFile(suffix: String, relPath: String): Boolean {
        checkCurrent()
        val family = rowFamily(suffix, relPath) ?: return false
        IosArchiveRows.write(family, accountId, "[]")
        return true
    }

    private fun rowFamily(suffix: String, relPath: String): ArchiveRowFamilies.Family? =
        if (suffix.isEmpty()) ArchiveRowFamilies.of(relPath)?.takeIf(IosArchiveRows::supports) else null

    private fun sessionName(relPath: String): String? = IosArchiveRules.fileNameIn(IOS_AGENT_SESSIONS, relPath)

    /** 课表缓存和成绩缓存在本机都是键值存储里的一个键。 */
    private fun cacheEntry(suffix: String, relPath: String): Pair<KeyValueStore, String>? {
        if (!IosArchiveRules.acceptsFile(suffix, relPath)) return null
        if (ArchiveScoreReport.isFamily(relPath)) {
            val studentId = ArchiveScoreReport.legacyStudentId(relPath) ?: return null
            return keyValueStore(ArchiveScoreReport.KEY + suffix) to ArchiveScoreReport.desktopKey(studentId)
        }
        val name = IosArchiveRules.fileNameIn(IOS_SCHEDULE_FILES, relPath) ?: return null
        return keyValueStore(IOS_SCHEDULE_CACHE_STORE + suffix) to name.removeSuffix(".json")
    }
}
