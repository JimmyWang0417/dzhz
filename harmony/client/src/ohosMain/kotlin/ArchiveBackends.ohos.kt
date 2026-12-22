package com.xjtu.toolbox.archive

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.PHONE_VERSION
import com.xjtu.toolbox.harmony.mobileAccounts
import com.xjtu.toolbox.harmony.readPrivateFile
import com.xjtu.toolbox.harmony.PhoneAgentFiles
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.archive.ArchiveRegistry.Carrier
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

actual fun archiveDataRoot(): String? = Host.directory

// Harmony stores the timetable in filesDir rather than in a data_cache directory.
actual fun archiveCacheRoot(): String? = null

actual fun archiveStoreBackend(): ArchiveStoreBackend {
    val epoch = AccountContext.switchEpoch
    val accounts = mobileAccounts.accountList().map { account ->
        ArchiveAccount(account.accountId, ArchiveNames.suffixFor(account.accountId), account.accountType.name, account.lastUsedAt)
    }
    return PhoneArchiveStores(accounts, epoch)
}

actual fun archiveFileBackend(): ArchiveFileBackend? {
    val (account, epoch) = mobileAccounts.withIdentityLock {
        AccountContext.activeAccountId to AccountContext.switchEpoch
    }
    val accounts = mobileAccounts.accountList().map { item ->
        ArchiveAccount(item.accountId, ArchiveNames.suffixFor(item.accountId), item.accountType.name, item.lastUsedAt)
    }
    return PhoneArchiveFiles(accounts, epoch)
}

/** Build the shared archive in memory. The settings host owns any later save operation. */
internal fun buildPhoneSettingsArchive(): Map<String, String> {
    val epoch = AccountContext.switchEpoch
    val accountRows = mobileAccounts.accountList()
    val accountIds = accountRows.map(Account::accountId).toSet()
    require(accountIds.size == accountRows.size && accountRows.none { it.accountId.isBlank() })
    val accounts = accountRows.map { account ->
        ArchiveAccount(
            accountId = account.accountId,
            suffix = ArchiveNames.suffixFor(account.accountId),
            accountType = account.accountType.name,
            lastUsedAt = account.lastUsedAt,
        )
    }
    require(ArchiveNames.detectCollision(accounts).isEmpty()) { "账号存档后缀冲突，请先解决账号列表" }
    val stores = PhoneArchiveStores(accounts, epoch)
    val files = PhoneArchiveFiles(accounts, epoch)
    val archiveFiles = buildList {
        val suffixes = (accounts.map { it.suffix } + listOf("default", "_")).distinct()
        suffixes.forEach { suffix ->
            files.list(suffix, "agent_sessions").forEach { path ->
                files.read(suffix, path)?.let { add(ArchiveFile(suffix, path, it)) }
            }
            files.list(suffix, "schedule").forEach { path ->
                scheduleFileOf(files, suffix, path)?.let(::add)
            }
        }
        readCustomCourses(accounts, epoch)?.let(::add)
        readJiaocaiShelf(epoch)?.let(::add)
    }
    assertArchiveCurrent(epoch, accountIds)
    return StoreArchive.export(
        accounts = accounts,
        createdBy = "harmony",
        appVersion = PHONE_VERSION,
        stores = stores.storeNames().mapNotNull(stores::readStore),
        files = archiveFiles,
    )
}

/** Encode the shared archive for the settings export action.
 *
 * Download task rows are deliberately absent from the Harmony projection. They
 * contain device paths and temporary media URLs, so this is a partial archive
 * by contract rather than a claim of a complete device image.
 */
internal fun buildPhoneSettingsArchiveZip(): ByteArray? {
    val archive = buildPhoneSettingsArchive()
    if (archive.keys.none { it == "manifest.json" }) return null
    return StoredArchiveZip.encode(archive)
}

/** Keep the shared archive's canonical score-report name and shape on Harmony. */
private fun scheduleFileOf(
    filesBackend: ArchiveFileBackend,
    suffix: String,
    relPath: String,
): ArchiveFile? {
    val content = filesBackend.read(suffix, relPath) ?: return null
    if (!ArchiveScoreReport.isFamily(relPath)) return ArchiveFile(suffix, relPath, content)
    val canonical = ArchiveScoreReport.toCanonical(content, filesBackend.mtimeMs(suffix, relPath) ?: 0L)
        ?: return null
    return ArchiveFile(suffix, ArchiveScoreReport.CANONICAL_REL, canonical)
}

/** Project only the existing appearance and navigation preferences. */
private class PhoneArchiveStores(accounts: List<ArchiveAccount>, private val epoch: Long) : ArchiveStoreBackend {
    private val actualByArchiveName = linkedMapOf<String, String>()

    init {
        val entries = ArchiveRegistry.allEntries().filterValues { entry ->
            entry.carrier == Carrier.PLAIN_KV && !entry.credential && !entry.excluded
        }
        entries.forEach { (base, entry) ->
            if (entry.scope == ArchiveRegistry.Scope.GLOBAL) {
                addIfPresent(base, base)
            } else {
                accounts.forEach { account ->
                    val archiveName = ArchivePaths.rawStoreName(base, account.suffix)
                    val actualCandidates = buildList {
                        if (base in AccountPreferences.names) addAll(AccountPreferences.stores(base, account.accountId))
                        add(base + AccountContext.scheduleSuffix(account.accountId))
                        add(base + AccountContext.suffixFor(account.accountId))
                    }.distinct()
                    actualCandidates.firstOrNull(::exists)?.let { actualByArchiveName[archiveName] = it }
                }
            }
        }
        // Legacy anonymous partitions have no manifest account row. Keep their established names.
        entries.filterValues { it.scope == ArchiveRegistry.Scope.ACCOUNT }.keys.forEach { base ->
            for (suffix in listOf("default", "_")) addIfPresent(base + suffix, base + suffix)
        }
    }

    private fun exists(rawName: String): Boolean = runCatching { keyValueStore(rawName).keys().isNotEmpty() }.getOrDefault(false)

    private fun addIfPresent(archiveName: String, actualName: String) {
        if (exists(actualName) && !actualByArchiveName.containsKey(archiveName)) {
            actualByArchiveName[archiveName] = actualName
        }
    }

    override fun storeNames(): List<String> = actualByArchiveName.keys.sorted()

    override fun readStore(rawName: String): StoreSnapshot? {
        if (AccountContext.switchEpoch != epoch) throw CancellationException("账号已切换")
        val actualName = actualByArchiveName[rawName] ?: return null
        val parsed = ArchiveNames.split(listOf(rawName), listOf("default", "_") + mobileAccounts.accountList().map { ArchiveNames.suffixFor(it.accountId) }).single()
        // Collection/RDB stores have a row protocol, not scalar key/value semantics.
        // They are exported through their dedicated file family once a native row
        // projection is available. Never serialize their internal manifests here.
        if (CollectionRows.layout(actualName) != null || ArchiveRegistry.entryFor(parsed.base).carrier == Carrier.ROOM_ROWS) return null
        val source = keyValueSnapshot(actualName, parsed.base) ?: return null
        return ArchiveCodec.normalizeWrittenAt(rawName, source)
    }
}

private fun keyValueSnapshot(name: String, base: String): Map<String, StoreValue>? {
    val store = runCatching { keyValueStore(name) }.getOrNull() ?: return null
    val keys = runCatching { store.keys() }.getOrNull().orEmpty()
    if (keys.isEmpty()) return null
    val values = linkedMapOf<String, StoreValue>()
    for (key in keys) {
        val raw = store.getString(key) ?: continue
        val value = when {
            ArchiveRegistry.isStringSet(base, key) ->
                runCatching { store.getStringSet(key) }.getOrNull()?.let { StoreValue.SetValue(it.toList()) }
                    ?: StoreValue.S(raw)
            raw.toBooleanStrictOrNull() != null -> StoreValue.B(raw.toBooleanStrict())
            raw.toIntOrNull() != null -> StoreValue.I(raw.toInt())
            raw.toLongOrNull() != null -> StoreValue.L(raw.toLong())
            raw.toFloatOrNull() != null -> StoreValue.F(raw.toFloat())
            else -> StoreValue.S(raw)
        }
        values[key] = value
    }
    return values.takeIf { it.isNotEmpty() }
}

/** Expose the public current-term code as a global archive entry, without an account identifier. */
private class PhoneArchiveFiles(
    accounts: List<ArchiveAccount>,
    private val epoch: Long,
) : ArchiveFileBackend {
    private val accountBySuffix = accounts.associate { it.suffix to it.accountId }
    private val validIds = accountBySuffix.values.toSet()

    override fun list(suffix: String, prefix: String): List<String> {
        if (!current()) return emptyList()
        val accountId = accountBySuffix[suffix].orEmpty().takeIf { it.isNotEmpty() }
        // Harmony stores the guest file namespace once. `default` is the canonical archive
        // suffix, while `_` is an Android compatibility suffix and must not duplicate it.
        if (accountId == null && suffix != "default") return emptyList()
        return when (prefix) {
            "agent_sessions" -> PhoneAgentFiles(accountId.orEmpty(), ::current).names()
                .filter { it.endsWith(".json") }
                .map { "agent_sessions/$it" }
                .sorted()
            "schedule" -> scheduleRecords(suffix, accountId).keys.map { "schedule/$it.json" }.sorted()
            else -> emptyList()
        }
    }

    override fun read(suffix: String, relPath: String): String? {
        if (!current()) return null
        val accountId = accountBySuffix[suffix].orEmpty()
        if (relPath.startsWith("agent_sessions/")) {
            return PhoneAgentFiles(accountId, ::current).read(relPath.removePrefix("agent_sessions/"))
        }
        if (!relPath.startsWith("schedule/")) return null
        val key = relPath.removePrefix("schedule/").removeSuffix(".json")
        return scheduleRecords(suffix, accountId.takeIf { it.isNotEmpty() })[key]?.second
    }

    override fun mtimeMs(suffix: String, relPath: String): Long? {
        if (!relPath.startsWith("schedule/")) return null
        val accountId = accountBySuffix[suffix].orEmpty()
        val key = relPath.removePrefix("schedule/").removeSuffix(".json")
        return scheduleRecords(suffix, accountId.takeIf { it.isNotEmpty() })[key]?.first
    }

    private fun scheduleRecords(suffix: String, accountId: String?): Map<String, Pair<Long, String>> {
        if (!current() || suffix !in accountBySuffix && suffix !in setOf("default", "_")) return emptyMap()
        val namespace = if (accountId.isNullOrEmpty()) "mobile_schedule_guest"
            else "mobile_schedule_account_" + base64UrlEncode(accountId.encodeToByteArray())
        val snapshot = readPrivateSnapshot(namespace).orEmpty()
        return snapshot.entries.mapNotNull { (key, value) ->
            if (key == "custom_courses" || !(ScheduleCache.isTimetableKey(key) || StoreLmsCache.isSnapshotKey(key))) return@mapNotNull null
            val separator = value.indexOf('\n')
            if (separator <= 0) return@mapNotNull null
            val writtenAt = value.substring(0, separator).toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
            val content = value.substring(separator + 1)
            val clean = if (StoreLmsCache.isActivitySnapshotKey(key)) {
                val payload = runCatching { Json.parseToJsonElement(content) }.getOrNull() ?: return@mapNotNull null
                StoreLmsCache.withoutTemporaryMedia(key, payload).toString()
            } else content
            key to (writtenAt to clean)
        }.toMap()
    }

    private fun current() = AccountContext.switchEpoch == epoch && mobileAccounts.accountList().map { it.accountId }.toSet() == validIds
}

private fun assertArchiveCurrent(epoch: Long, accountIds: Set<String>) = mobileAccounts.withIdentityLock {
    check(AccountContext.switchEpoch == epoch && mobileAccounts.accountList().map { it.accountId }.toSet() == accountIds) {
        "账号已切换，请重新导出"
    }
}

private fun readCustomCourses(accounts: List<ArchiveAccount>, epoch: Long): ArchiveFile? {
    val ownerIds = listOf("") + accounts.map { it.accountId }
    val rows = mutableListOf<JsonElement>()
    for (owner in ownerIds) {
        if (AccountContext.switchEpoch != epoch) throw CancellationException("账号已切换")
        val name = if (owner.isEmpty()) "mobile_schedule_guest"
            else "mobile_schedule_account_" + base64UrlEncode(owner.encodeToByteArray())
        val store = keyValueStore(name) as? CollectionRows.Store ?: continue
        if (!store.supportsRows("custom_courses")) continue
        rows += mobileAccounts.withIdentityLock {
            check(AccountContext.switchEpoch == epoch)
            store.editRows("custom_courses") { mapRows(emptyList()) { it } }
        }
    }
    if (rows.isEmpty()) return null
    val json = JsonArray(rows)
    if (json.isEmpty()) return null
    return ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, ArchiveRowFamilies.rowsForArchive(ArchiveRowFamilies.Family.CUSTOM_COURSES, json.toString()) ?: return null)
}

private fun readJiaocaiShelf(epoch: Long): ArchiveFile? {
    if (AccountContext.switchEpoch != epoch) throw CancellationException("账号已切换")
    val store = keyValueStore("jiaocai1_shelf") as? CollectionRows.Store ?: return null
    if (!store.supportsRows("rows")) return null
    val rows = store.editRows("rows") {
        mapRows(emptyList()) { element ->
            (element as? JsonObject)?.takeUnless { (it["ssno"] as? JsonPrimitive)?.content?.let(::isLocalPdfSsno) == true }
        }
    }
    val json = JsonArray(rows)
    if (json.isEmpty()) return null
    return ArchiveFile("", ArchiveRowFamilies.JIAOCAI_SHELF_REL, ArchiveRowFamilies.rowsForArchive(ArchiveRowFamilies.Family.JIAOCAI_SHELF, json.toString()) ?: return null)
}

private fun readPrivateSnapshot(namespace: String): Map<String, String>? {
    val name = base64UrlEncode(namespace.encodeToByteArray())
    val bytes = readPrivateFile("${Host.directory}/$name", 16 * 1024 * 1024) ?: return null
    return runCatching { Json.decodeFromString<Map<String, String>>(bytes.decodeToString(throwOnInvalidSequence = true)) }
        .getOrNull()
}
