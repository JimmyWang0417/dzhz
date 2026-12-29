package com.xjtu.toolbox.ios

import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRedLines
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootPath
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 没登录时留下的数据也在存档里占一格，后缀与其他端一致。 */
internal val IOS_ANONYMOUS_SUFFIXES = listOf("default", "_")

private const val SHELF_STORE = "jiaocai1_shelf"
internal const val IOS_AGENT_SESSIONS = "agent_sessions"
internal const val IOS_SCHEDULE_FILES = "schedule"

/**
 * 哪些数据可以进出存档。公共层的登记表只挡登记过的凭据，没登记的一律放行，
 * 而普通存储目录里还有只对这台手机有意义的（装机标记、演示账号、学籍信息缓存），所以这里反过来只放认识的。
 * 钥匙串不在那个目录里，本来就读不到。
 */
internal object IosArchiveRules {
    /** 在 iOS 上存进钥匙串的几份。别的端的存档里若有同名的明文，也不收。 */
    private val keychainStores = setOf("agent_settings")

    private fun isForbidden(name: String): Boolean =
        name in keychainStores || ArchiveRegistry.isCredential(name) || ArchiveRegistry.isExcluded(name) ||
            ArchiveRedLines.isProtected(name)

    /** [base] 是去掉账号后缀的存储名。 */
    fun acceptsStore(base: String): Boolean {
        if (isForbidden(base)) return false
        // 这两份在存档里写成文件，不重复出现
        if (base == IOS_SCHEDULE_CACHE_STORE || base == ArchiveScoreReport.KEY) return false
        val entry = ArchiveRegistry.allEntries()[base] ?: return base in AccountPreferences.names
        return entry.carrier == ArchiveRegistry.Carrier.PLAIN_KV
    }

    /** 写到哪份存储由文件内容里的名字决定，和它在压缩包里的路径对不上的不收。 */
    fun isNamed(content: ByteArray, base: String, suffix: String): Boolean =
        runCatching { ArchiveCodec.decodeStore(content.decodeToString()).snapshot.rawName }.getOrNull() == base + suffix

    /** 写入前的最后一道：这时只有带后缀的名字，凭据类的名字加上任何后缀都拒绝。 */
    fun requireWritable(rawName: String) {
        val forbidden = !ArchivePaths.isSafeSegment(rawName) || isForbidden(rawName) ||
            (ArchiveRedLines.allNames() + keychainStores).any { rawName.startsWith("${it}_") || rawName == "${it}default" }
        require(!forbidden) { IosStrings.current.archiveWriteForbidden(rawName) }
    }

    fun acceptsFile(suffix: String, relPath: String): Boolean {
        if (suffix.isEmpty()) return ArchiveRowFamilies.of(relPath)?.let(IosArchiveRows::supports) == true
        if (!ArchivePaths.isSafeSuffix(suffix)) return false
        if (ArchiveScoreReport.isFamily(relPath)) return ArchiveScoreReport.studentIdOf(suffix, null) != null
        return fileNameIn(IOS_AGENT_SESSIONS, relPath) != null || fileNameIn(IOS_SCHEDULE_FILES, relPath) != null
    }

    /** `<family>/<名字>.json` 里的「名字.json」；多一层目录、别的扩展名都不认。 */
    fun fileNameIn(family: String, relPath: String): String? =
        relPath.removePrefix("$family/")
            .takeIf { it != relPath && it.endsWith(".json") && !it.startsWith(".") && ArchivePaths.isSafeSegment(it) }
}

/** 读出本机可以进存档的全部内容。 */
internal object IosArchiveSnapshot {
    /** 钥匙串读不到时账号表是空的，这时算出来的「本机数据」少一大截，同步会当成用户删掉了。 */
    fun accounts(): List<ArchiveAccount> {
        val state = iosAccounts.current()
        check(state.ready && !state.unavailable) { IosStrings.current.archiveAccountsUnavailable }
        val accounts = state.accounts.map {
            ArchiveAccount(it.accountId, ArchiveNames.suffixFor(it.accountId), it.accountType.name, it.lastUsedAt)
        }
        check(ArchiveNames.detectCollision(accounts).isEmpty()) { IosStrings.current.archiveAccountCollision }
        return accounts
    }

    fun suffixes(accounts: List<ArchiveAccount>): List<String> =
        (accounts.map { it.suffix } + IOS_ANONYMOUS_SUFFIXES).distinct()

    fun stores(accounts: List<ArchiveAccount>): List<StoreSnapshot> =
        ArchiveNames.split(archiveStoreBackend().storeNames(), suffixes(accounts))
            .filter { IosArchiveRules.acceptsStore(it.base) }
            .mapNotNull { store(it.raw, it.base) }

    /** 一份存储的现状；没有内容是 null。 */
    fun store(rawName: String, base: String): StoreSnapshot? {
        val source = keyValueStore(rawName)
        val values = source.keys().mapNotNull { key ->
            source.getString(key)?.let { raw ->
                val value = if (ArchiveRegistry.isStringSet(base, key)) {
                    StoreValue.SetValue(raw.split('\u0000').filter { it.isNotEmpty() })
                } else typed(raw)
                key to value
            }
        }
        if (values.isEmpty()) return null
        return ArchiveCodec.normalizeWrittenAt(rawName, values.toMap())
    }

    /** 落盘只有文本，类型靠内容认。要能原样写回去才算数字，否则 `3.10`、`007` 会被改掉。 */
    private fun typed(raw: String): StoreValue {
        if ('\u0000' in raw) return StoreValue.SetValue(raw.split('\u0000').filter { it.isNotEmpty() })
        raw.toBooleanStrictOrNull()?.let { return StoreValue.B(it) }
        raw.toIntOrNull()?.takeIf { it.toString() == raw }?.let { return StoreValue.I(it) }
        raw.toLongOrNull()?.takeIf { it.toString() == raw }?.let { return StoreValue.L(it) }
        raw.toFloatOrNull()?.takeIf { it.isFinite() && it.toString() == raw }?.let { return StoreValue.F(it) }
        return StoreValue.S(raw)
    }

    fun files(accounts: List<ArchiveAccount>): List<ArchiveFile> = buildList {
        for (suffix in suffixes(accounts)) {
            IosAgentSessionFiles.names(suffix).forEach { name ->
                IosAgentSessionFiles.read(suffix, name)?.let { add(ArchiveFile(suffix, "$IOS_AGENT_SESSIONS/$name", it)) }
            }
            val cache = keyValueStore(IOS_SCHEDULE_CACHE_STORE + suffix)
            cache.keys().sorted().forEach { key ->
                val path = "$IOS_SCHEDULE_FILES/$key.json"
                if (key.endsWith(ArchiveCodec.WRITTEN_AT_SUFFIX) || !IosArchiveRules.acceptsFile(suffix, path)) return@forEach
                // 成绩缓存有自己的一份存储，名字撞上了以那一份为准
                if (ArchiveScoreReport.isFamily(path)) return@forEach
                cache.getString(key)?.let { add(ArchiveFile(suffix, path, it)) }
            }
        }
        for (account in accounts) {
            val raw = keyValueStore(ArchiveScoreReport.KEY + account.suffix).getString(ArchiveScoreReport.desktopKey(account.accountId))
            raw?.let { ArchiveScoreReport.toCanonical(it, iosNowMs()) }
                ?.let { add(ArchiveFile(account.suffix, ArchiveScoreReport.CANONICAL_REL, it)) }
        }
        for (family in ArchiveRowFamilies.Family.entries.filter(IosArchiveRows::supports)) {
            val raw = IosArchiveRows.readAll(family, accounts.map { it.accountId })
            ArchiveRowFamilies.rowsForArchive(family, raw)?.let { add(ArchiveFile("", family.relPath, it)) }
        }
    }
}

/**
 * 自建日程和教材书架，各是一个键值存储里的一整段 JSON 数组。
 * 下载任务不进存档：里面是本机的文件位置和会过期的地址，换一台设备都用不上。
 */
internal object IosArchiveRows {
    fun supports(family: ArchiveRowFamilies.Family): Boolean = family != ArchiveRowFamilies.Family.DOWNLOAD_TASKS

    private fun store(family: ArchiveRowFamilies.Family, accountId: String?): KeyValueStore = when (family) {
        // 自建日程不分账号存，每一行自己带账号
        ArchiveRowFamilies.Family.CUSTOM_COURSES -> keyValueStore(IOS_CUSTOM_COURSE_STORE)
        ArchiveRowFamilies.Family.JIAOCAI_SHELF -> keyValueStore(SHELF_STORE)
        ArchiveRowFamilies.Family.DOWNLOAD_TASKS -> error(IosStrings.current.archiveDownloadTasksExcluded)
    }

    /** 某个账号看得到的行。本地导入的 PDF 原件不在存档里，那几行不带。 */
    fun read(family: ArchiveRowFamilies.Family, accountId: String?): String? {
        val raw = store(family, accountId).getString(family.key) ?: return null
        if (family != ArchiveRowFamilies.Family.JIAOCAI_SHELF) return raw
        return JsonArray(rows(raw).filterNot(::isLocalPdf)).toString()
    }

    /** 所有账号的书架合成一份，同一本书取最近读过的；不然切到书架为空的账号，同步会当成全删了。 */
    fun readAll(family: ArchiveRowFamilies.Family, accountIds: List<String>): String? {
        if (family != ArchiveRowFamilies.Family.JIAOCAI_SHELF) return read(family, null)
        return accountIds.flatMap { rows(read(family, it)) }
            .groupBy { it.text("ssno").orEmpty() }
            .filterKeys { it.isNotBlank() }
            .map { (_, same) -> same.maxBy { (it["lastReadAt"] as? JsonPrimitive)?.longOrNull ?: 0L } }
            .takeIf { it.isNotEmpty() }
            ?.let { JsonArray(it).toString() }
    }

    fun write(family: ArchiveRowFamilies.Family, accountId: String?, content: String) {
        val target = store(family, accountId)
        val text = if (family == ArchiveRowFamilies.Family.JIAOCAI_SHELF) {
            val local = rows(target.getString(family.key)).filter(::isLocalPdf)
            JsonArray(local + rows(content).filterNot(::isLocalPdf)).toString()
        } else content
        target.putStringDurably(family.key, text)
    }

    private fun rows(raw: String?): List<JsonObject> {
        if (raw.isNullOrBlank()) return emptyList()
        return (AppJson.parseToJsonElement(raw) as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    }

    private fun isLocalPdf(row: JsonObject): Boolean = row.text("ssno")?.let(::isLocalPdfSsno) == true

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}

/** 小岱的对话记录，每个账号一个目录，目录名与桌面一致。 */
internal object IosAgentSessionFiles {
    private fun directory(suffix: String): String {
        require(ArchivePaths.isSafeSuffix(suffix)) { IosStrings.current.archiveInvalidAccountSuffix }
        return "${keyValueStoreRootPath()}/$IOS_AGENT_SESSIONS$suffix"
    }

    fun names(suffix: String): List<String> =
        (NSFileManager.defaultManager.contentsOfDirectoryAtPath(directory(suffix), null) ?: emptyList<Any?>())
            .filterIsInstance<String>()
            .filter { IosArchiveRules.fileNameIn(IOS_AGENT_SESSIONS, "$IOS_AGENT_SESSIONS/$it") != null }
            .sorted()

    fun read(suffix: String, name: String): String? = readIosText("${directory(suffix)}/$name")

    fun write(suffix: String, name: String, content: String) = writeIosFile("${directory(suffix)}/$name", content.encodeToByteArray())

    fun remove(suffix: String, name: String): Boolean =
        NSFileManager.defaultManager.removeItemAtPath("${directory(suffix)}/$name", null)
}

internal fun readIosText(path: String): String? = NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null)

/** 整份替换，写到一半断电不会留下半个文件。 */
internal fun writeIosFile(path: String, bytes: ByteArray) {
    val folder = path.substringBeforeLast('/')
    NSFileManager.defaultManager.createDirectoryAtPath(folder, withIntermediateDirectories = true, attributes = null, error = null)
    check(bytes.toNSData().writeToFile(path, atomically = true)) { IosStrings.current.commonFileWriteFailed }
}
