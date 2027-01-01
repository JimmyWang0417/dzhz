package com.xjtu.toolbox.archive

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.PHONE_VERSION
import com.xjtu.toolbox.harmony.attemptUnlessCancelled
import com.xjtu.toolbox.harmony.syncScalar
import com.xjtu.toolbox.harmony.syncSnapshot
import com.xjtu.toolbox.harmony.isAgentSessionFileName
import com.xjtu.toolbox.harmony.lastModifiedMillis
import com.xjtu.toolbox.harmony.mobileAccounts
import com.xjtu.toolbox.harmony.pickArchiveBytes
import com.xjtu.toolbox.harmony.privateFileExists
import com.xjtu.toolbox.harmony.readPrivateFile
import com.xjtu.toolbox.harmony.removePrivateFile
import com.xjtu.toolbox.harmony.replacePrivateFile
import com.xjtu.toolbox.harmony.PhoneAgentFiles
import com.xjtu.toolbox.harmony.HarmonySyncZipCodec
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.SystemZipCodec
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.profile.profileAvatarFileName
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.archive.ArchiveRegistry.Carrier
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.WrittenAtKeyValueStore
import com.xjtu.toolbox.platform.isWrittenAtExcludedStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock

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

internal const val MAX_CUSTOM_AVATAR_BYTES = 5 * 1024 * 1024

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

/** Build the binary shared archive including per-account custom avatars (never school portraits). */
internal fun buildPhoneSettingsArchiveBinary(): Map<String, ByteArray> {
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
    val customAvatars = readCustomAvatars(accounts) { AccountContext.switchEpoch == epoch }
    assertArchiveCurrent(epoch, accountIds)
    return StoreArchive.exportBinary(
        accounts = accounts,
        createdBy = "harmony",
        appVersion = PHONE_VERSION,
        stores = stores.storeNames().mapNotNull(stores::readStore),
        files = archiveFiles,
        binaryFiles = customAvatars,
    )
}

/** Encode the shared archive for the settings export action.
 *
 * Download task rows are deliberately absent from the Harmony projection. They
 * contain device paths and temporary media URLs, so this is a partial archive
 * by contract rather than a claim of a complete device image.
 */
internal fun buildPhoneSettingsArchiveZip(): ByteArray? {
    val archive = buildPhoneSettingsArchiveBinary()
    if (archive.keys.none { it == "manifest.json" }) return null
    return HarmonySyncZipCodec.encode(archive)
}

/** Keep the shared archive's canonical score-report name and shape on Harmony. */
internal fun scheduleFileOf(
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

private fun accountStoreCandidates(base: String, accountId: String, forExport: Boolean = false): List<String> {
    val lossless = base + AccountContext.scheduleSuffix(accountId)
    // The previous lossy suffix may name an entirely different account.
    if (base == "inbox" || base == "lms_due") return listOf(lossless)
    return buildList {
        if (base in AccountPreferences.names) {
            val current = AccountPreferences.stores(base, accountId)
            if (forExport) addAll(current) else current.firstOrNull()?.let(::add)
        }
        add(lossless)
        add(base + AccountContext.suffixFor(accountId))
    }.distinct()
}

private fun storeHasKeys(name: String): Boolean {
    val store = keyValueStore(name)
    return store.withFreshSnapshot { store.keys().isNotEmpty() }
}

private fun uniqueArchiveOwners(accounts: List<ArchiveAccount>): Map<String, String> {
    // Local and downloaded account lists may be valid independently but collide after merging.
    require(ArchiveNames.detectCollision(accounts).isEmpty() && accounts.distinctBy { it.suffix }.size == accounts.size) {
        "账号存档后缀冲突，请先解决账号列表"
    }
    return accounts.associate { it.suffix to it.accountId }
}

// A remote entry outside this projection must survive sync even when absent locally.
private val phoneStoreEntries by lazy {
    ArchiveRegistry.allEntries().filter { (base, entry) ->
        base != ArchiveScoreReport.KEY && entry.carrier == Carrier.PLAIN_KV &&
            !entry.credential && !entry.excluded && !ArchiveRegistry.isCredential(base) &&
            !ArchiveRegistry.isExcluded(base) && !isInternalRowNamespace(base)
    }
}

internal fun phoneSyncAcceptsStore(base: String, suffix: String): Boolean {
    val entry = phoneStoreEntries[base] ?: return false
    return if (entry.scope == ArchiveRegistry.Scope.GLOBAL) suffix.isEmpty() else suffix.isNotEmpty()
}

private const val AGENT_SESSIONS_PREFIX = "agent_sessions/"
private const val SCHEDULE_PREFIX = "schedule/"

private fun scheduleKeyOf(relPath: String): String? {
    if (ArchiveScoreReport.isFamily(relPath)) return null
    val key = relPath.removePrefix(SCHEDULE_PREFIX)
        .takeIf { it != relPath && it.endsWith(".json") }
        ?.removeSuffix(".json")
        ?: return null
    if (key == "custom_courses" || "/" in key) return null
    return key.takeIf { ScheduleCache.isTimetableKey(it) || StoreLmsCache.isSnapshotKey(it) }
}

internal fun phoneSyncAcceptsFile(suffix: String, relPath: String): Boolean = when {
    suffix.isEmpty() -> relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL ||
        relPath == ArchiveRowFamilies.JIAOCAI_SHELF_REL
    // Only "default" is written back for the guest. A legacy "_" file belongs to another projection.
    suffix == "_" -> false
    relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL || relPath == ArchiveScoreReport.CANONICAL_REL -> suffix != "default"
    relPath.startsWith(AGENT_SESSIONS_PREFIX) -> isAgentSessionFileName(relPath.removePrefix(AGENT_SESSIONS_PREFIX))
    else -> scheduleKeyOf(relPath) != null
}

/** Project only the existing appearance and navigation preferences. */
internal class PhoneArchiveStores(
    accounts: List<ArchiveAccount>,
    private val epoch: Long,
    private val accountListProvider: () -> List<Account> = { mobileAccounts.accountList() },
    private val currentCheck: () -> Boolean = { AccountContext.switchEpoch == epoch },
) : ArchiveStoreBackend {
    private val actualByArchiveName = linkedMapOf<String, String>()

    init {
        uniqueArchiveOwners(accounts)
        val entries = phoneStoreEntries
        entries.forEach { (base, entry) ->
            if (entry.scope == ArchiveRegistry.Scope.GLOBAL) {
                addIfPresent(base, base)
            } else {
                accounts.forEach { account ->
                    val archiveName = ArchivePaths.rawStoreName(base, account.suffix)
                    accountStoreCandidates(base, account.accountId, forExport = true).firstOrNull(::storeHasKeys)
                        ?.let { actualByArchiveName[archiveName] = it }
                }
            }
        }
        // Legacy anonymous partitions have no manifest account row. Keep their established names.
        entries.filterValues { it.scope == ArchiveRegistry.Scope.ACCOUNT }.keys.forEach { base ->
            for (suffix in listOf("default", "_")) addIfPresent(base + suffix, base + suffix)
        }
    }

    private fun addIfPresent(archiveName: String, actualName: String) {
        if (storeHasKeys(actualName) && !actualByArchiveName.containsKey(archiveName)) {
            actualByArchiveName[archiveName] = actualName
        }
    }

    override fun storeNames(): List<String> = actualByArchiveName.keys.sorted()

    override fun readStore(rawName: String): StoreSnapshot? {
        if (!currentCheck()) throw CancellationException("账号已切换")
        val actualName = actualByArchiveName[rawName] ?: return null
        val parsed = ArchiveNames.split(listOf(rawName), listOf("default", "_") + accountListProvider().map { ArchiveNames.suffixFor(it.accountId) }).single()
        // Collection/RDB stores for ROOM_ROWS and internal Harmony row namespaces use
        // dedicated file families. PLAIN_KV stores backed by RowDocuments expose normal
        // scalar key/value semantics and stay readable here (matching Android RecordPreferences).
        if (isInternalRowNamespace(actualName) || ArchiveRegistry.entryFor(parsed.base).carrier == Carrier.ROOM_ROWS) return null
        val source = keyValueSnapshot(actualName, parsed.base) ?: return null
        return ArchiveCodec.normalizeWrittenAt(rawName, source)
    }
}

private fun isInternalRowNamespace(actualName: String): Boolean =
    actualName == "mobile_schedule_guest" ||
        actualName.startsWith("mobile_schedule_account_") ||
        actualName.startsWith("agent_index_") ||
        actualName.startsWith("calendar_sync_") ||
        actualName.startsWith("download_history_")

private fun keyValueSnapshot(name: String, base: String): Map<String, StoreValue>? {
    val store = keyValueStore(name)
    return store.syncSnapshot<StoreValue> { key, raw ->
        if (ArchiveRegistry.isStringSet(base, key)) {
            attemptUnlessCancelled { store.getStringSet(key) }.getOrNull()?.let { StoreValue.SetValue(it.toList()) }
                ?: StoreValue.S(raw)
        } else when (val value = syncScalar(raw)) {
            is Boolean -> StoreValue.B(value)
            is Int -> StoreValue.I(value)
            is Long -> StoreValue.L(value)
            is Float -> StoreValue.F(value)
            else -> StoreValue.S(raw)
        }
    }.takeIf { it.isNotEmpty() }
}

private fun KeyValueStore.putArchiveValue(name: String, key: String, value: StoreValue?, at: Long?) {
    require(!key.endsWith(ArchiveCodec.WRITTEN_AT_SUFFIX))
    val raw = when (value) {
        null -> null
        is StoreValue.S -> value.v
        is StoreValue.B -> value.v.toString()
        is StoreValue.I -> value.v.toString()
        is StoreValue.L -> value.v.toString()
        is StoreValue.F -> value.v.also { require(it.isFinite()) }.toString()
        is StoreValue.SetValue -> Json.encodeToString(value.v.toSet())
    }
    if (this is WrittenAtKeyValueStore) {
        putWithWrittenAt(key, raw, at)
    } else {
        // RowDocuments projects non-row keys into the backing FileStore in the same snapshot.
        putStringDurably(key, raw)
        if (!isWrittenAtExcludedStore(name)) {
            putStringDurably(key + ArchiveCodec.WRITTEN_AT_SUFFIX, at?.takeIf { raw != null }?.toString())
        }
    }
}

/** Expose the public current-term code as a global archive entry, without an account identifier. */
internal class PhoneArchiveFiles(
    accounts: List<ArchiveAccount>,
    private val epoch: Long,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val accountListProvider: () -> List<Account> = { mobileAccounts.accountList() },
    private val currentCheck: () -> Boolean = { AccountContext.switchEpoch == epoch },
) : ArchiveFileBackend {
    private val accountBySuffix = uniqueArchiveOwners(accounts)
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
            "schedule" -> buildList {
                addAll(scheduleRecords(suffix, accountId).keys.map { "schedule/$it.json" })
                if (scoreReportRecord(suffix, accountId) != null) add(ArchiveScoreReport.CANONICAL_REL)
            }.distinct().sorted()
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
        if (ArchiveScoreReport.isFamily(relPath)) {
            return scoreReportRecord(suffix, accountId.takeIf { it.isNotEmpty() })?.second
        }
        val key = relPath.removePrefix("schedule/").removeSuffix(".json")
        return scheduleRecords(suffix, accountId.takeIf { it.isNotEmpty() })[key]?.second
    }

    override fun mtimeMs(suffix: String, relPath: String): Long? {
        if (!relPath.startsWith("schedule/")) return null
        val accountId = accountBySuffix[suffix].orEmpty()
        if (ArchiveScoreReport.isFamily(relPath)) {
            return scoreReportRecord(suffix, accountId.takeIf { it.isNotEmpty() })?.first
        }
        val key = relPath.removePrefix("schedule/").removeSuffix(".json")
        return scheduleRecords(suffix, accountId.takeIf { it.isNotEmpty() })[key]?.first
    }

    /** Export legacy score_report<suffix> (or global score_report fallback) in canonical {"at","grades"} shape. */
    private fun scoreReportRecord(suffix: String, accountId: String?): Pair<Long, String>? {
        if (!current() || accountId.isNullOrBlank() || suffix !in accountBySuffix) return null
        val storeName = (ArchiveScoreReport.KEY + suffix)
            .takeIf { ArchivePaths.isSafeSuffix(suffix) && ArchivePaths.isSafeSegment(it) }
            ?: return null
        val key = ArchiveScoreReport.desktopKey(accountId)
        val scopedRaw = attemptUnlessCancelled {
            val store = keyValueStore(storeName)
            store.withFreshSnapshot { store.getString(key) }
        }.getOrNull()
        val raw: String
        val sourceStore: String
        if (scopedRaw != null) {
            raw = scopedRaw
            sourceStore = storeName
        } else {
            raw = attemptUnlessCancelled {
                val store = keyValueStore(ArchiveScoreReport.KEY)
                store.withFreshSnapshot { store.getString(key) }
            }.getOrNull() ?: return null
            sourceStore = ArchiveScoreReport.KEY
        }
        val storePath = "${Host.directory}/${base64UrlEncode(sourceStore.encodeToByteArray())}"
        val at = lastModifiedMillis(storePath).takeIf { it > 0L } ?: now()
        val canonical = ArchiveScoreReport.toCanonical(raw, at) ?: return null
        return at to canonical
    }

    private fun scheduleRecords(suffix: String, accountId: String?): Map<String, Pair<Long, String>> {
        if (!current() || suffix !in accountBySuffix && suffix !in setOf("default", "_")) return emptyMap()
        val namespace = if (accountId.isNullOrEmpty()) "mobile_schedule_guest"
            else "mobile_schedule_account_" + base64UrlEncode(accountId.encodeToByteArray())
        val store = attemptUnlessCancelled { keyValueStore(namespace) }.getOrNull() ?: return emptyMap()
        return attemptUnlessCancelled {
            store.withFreshSnapshot {
                store.keys().mapNotNull { key ->
                    if (key == "custom_courses" || !(ScheduleCache.isTimetableKey(key) || StoreLmsCache.isSnapshotKey(key))) return@mapNotNull null
                    val value = attemptUnlessCancelled { store.getString(key) }.getOrNull() ?: return@mapNotNull null
                    val separator = value.indexOf('\n')
                    if (separator <= 0) return@mapNotNull null
                    val writtenAt = value.substring(0, separator).toLongOrNull()?.takeIf { it >= 0 } ?: return@mapNotNull null
                    val content = value.substring(separator + 1)
                    val clean = if (StoreLmsCache.isActivitySnapshotKey(key)) {
                        val payload = attemptUnlessCancelled { Json.parseToJsonElement(content) }.getOrNull() ?: return@mapNotNull null
                        StoreLmsCache.withoutTemporaryMedia(key, payload).toString()
                    } else content
                    key to (writtenAt to clean)
                }.toMap()
            }
        }.getOrDefault(emptyMap())
    }

    private fun current() = currentCheck() && accountListProvider().map { it.accountId }.toSet() == validIds
}

internal fun assertArchiveCurrent(epoch: Long, accountIds: Set<String>) = mobileAccounts.withIdentityLock {
    check(AccountContext.switchEpoch == epoch && mobileAccounts.accountList().map { it.accountId }.toSet() == accountIds) {
        "账号已切换，请重新导出"
    }
}

internal fun readCustomCourses(
    accounts: List<ArchiveAccount>,
    epoch: Long,
    currentCheck: () -> Boolean = { AccountContext.switchEpoch == epoch },
): ArchiveFile? {
    val ownerIds = listOf("") + accounts.map { it.accountId }
    val rows = mutableListOf<JsonElement>()
    for (owner in ownerIds) {
        if (!currentCheck()) throw CancellationException("账号已切换")
        val name = if (owner.isEmpty()) "mobile_schedule_guest"
            else "mobile_schedule_account_" + base64UrlEncode(owner.encodeToByteArray())
        val store = keyValueStore(name) as? CollectionRows.Store ?: continue
        if (!store.supportsRows("custom_courses")) continue
        rows += mobileAccounts.withIdentityLock {
            check(currentCheck())
            store.editRows("custom_courses") { mapRows(emptyList()) { it } }
        }
    }
    if (rows.isEmpty()) return null
    val json = JsonArray(rows)
    if (json.isEmpty()) return null
    return ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, ArchiveRowFamilies.rowsForArchive(ArchiveRowFamilies.Family.CUSTOM_COURSES, json.toString()) ?: return null)
}

internal fun readJiaocaiShelf(
    epoch: Long,
    currentCheck: () -> Boolean = { AccountContext.switchEpoch == epoch },
): ArchiveFile? {
    if (!currentCheck()) throw CancellationException("账号已切换")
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

/** Collect only per-account custom avatars (never school portraits or guest entries). */
internal fun readCustomAvatars(
    accounts: List<ArchiveAccount>,
    currentCheck: () -> Boolean,
): List<ArchiveBinaryFile> = accounts.mapNotNull { account ->
    if (!currentCheck()) throw CancellationException("账号已切换")
    if (account.accountId.isBlank() || !ArchivePaths.isSafeSuffix(account.suffix)) return@mapNotNull null
    val name = profileAvatarFileName(account.accountId, custom = true)
    if (!ArchivePaths.isSafeRelativePath(name)) return@mapNotNull null
    val bytes = readPrivateFile("${Host.directory}/$name", MAX_CUSTOM_AVATAR_BYTES) ?: return@mapNotNull null
    ArchiveBinaryFile(account.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL, bytes)
}.distinctBy { it.suffix }

private fun readPrivateSnapshot(namespace: String): Map<String, String>? {
    val name = base64UrlEncode(namespace.encodeToByteArray())
    val bytes = readPrivateFile("${Host.directory}/$name", 16 * 1024 * 1024) ?: return null
    return attemptUnlessCancelled { Json.decodeFromString<Map<String, String>>(bytes.decodeToString(throwOnInvalidSequence = true)) }
        .getOrNull()
}

/** Pick a full shared archive ZIP and decode its safe text entries in memory. */
internal suspend fun pickPhoneArchiveEntries(): Map<String, String>? {
    val zip = pickArchiveBytes(SharedArchiveImport.MAX_ZIP_TOTAL_BYTES.toInt()) ?: return null
    return try {
        withContext(Dispatchers.Default) {
            SharedArchiveImport.readZipEntries(zip, SystemZipCodec)
        }
    } finally {
        zip.fill(0)
    }
}

internal fun phoneArchiveImportLedger(): ArchiveImportLedger =
    KeyValueArchiveImportLedger(keyValueStore(SharedArchiveImport.LEDGER_STORE))

internal fun phoneArchiveImportTarget(
    manifest: ArchiveManifest,
    isCurrent: () -> Boolean,
): ArchiveImportTarget {
    val epoch = AccountContext.switchEpoch
    val localAccounts = mobileAccounts.accountList().map { account ->
        ArchiveAccount(
            accountId = account.accountId,
            suffix = ArchiveNames.suffixFor(account.accountId),
            accountType = account.accountType.name,
            lastUsedAt = account.lastUsedAt,
        )
    }
    val mergedAccounts = (manifest.accounts + localAccounts).distinctBy(ArchiveAccount::accountId)
    return PhoneArchiveImportTarget(mergedAccounts, epoch, isCurrent)
}

/**
 * HarmonyOS platform storage mapping for [SharedArchiveImport]:
 * - Plain KV stores (credentials, excluded stores, ledger, and row-backed stores blocked)
 * - `agent_sessions/` via [PhoneAgentFiles]
 * - `schedule/` timetable and LMS snapshots (temporary media scrubbed) in `mobile_schedule_*`
 * - Score report family in `score_report<suffix>` with canonical `{"at","grades"}` shape
 * - `custom_courses` rows in `mobile_schedule_*` with per-owner rollback
 * - `jiaocai_shelf` rows in `jiaocai1_shelf` preserving all local PDF entries
 * - `download_tasks` intentionally skipped
 */
internal class PhoneArchiveImportTarget(
    accounts: List<ArchiveAccount>,
    private val epoch: Long,
    private val isCurrent: () -> Boolean,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val activeAccountProvider: () -> String? = { AccountContext.activeAccountId },
    private val checkEpoch: Boolean = true,
) : ArchiveImportTarget {

    private val accountBySuffix = uniqueArchiveOwners(accounts)
    private val suffixes = (accounts.map(ArchiveAccount::suffix) + listOf("default", "_")).distinct()
    private val allowedOwners = (listOf("") + accounts.map(ArchiveAccount::accountId)).distinct().toSet()

    private fun checkCurrent() {
        if ((checkEpoch && AccountContext.switchEpoch != epoch) || !isCurrent()) {
            throw CancellationException("账号已切换")
        }
    }

    private fun isAlive(): Boolean = (!checkEpoch || AccountContext.switchEpoch == epoch) && isCurrent()

    private fun scheduleNamespace(accountId: String?): String =
        if (accountId.isNullOrEmpty()) "mobile_schedule_guest"
        else "mobile_schedule_account_" + base64UrlEncode(accountId.encodeToByteArray())

    private fun isBlockedStore(base: String, actualName: String): Boolean =
        base == SharedArchiveImport.LEDGER_STORE ||
            ArchiveRegistry.isCredential(base) ||
            ArchiveRegistry.isExcluded(base) ||
            ArchiveRegistry.entryFor(base).carrier == Carrier.ROOM_ROWS ||
            isInternalRowNamespace(actualName)

    private fun resolveStore(rawName: String): Pair<String, String>? {
        val registeredGlobal = ArchiveRegistry.allEntries()[rawName]
        val (base, suffix) = if (registeredGlobal != null && registeredGlobal.scope == ArchiveRegistry.Scope.GLOBAL) {
            rawName to ""
        } else {
            val parsed = ArchiveNames.split(listOf(rawName), suffixes).single()
            parsed.base to parsed.suffix
        }
        if (!ArchivePaths.isSafeSegment(base) || !ArchivePaths.isSafeSuffix(suffix)) return null
        val actualName = if (suffix.isEmpty() || ArchiveRegistry.entryFor(base).scope == ArchiveRegistry.Scope.GLOBAL) {
            base
        } else {
            val accountId = accountBySuffix[suffix]
            if (accountId != null) {
                val candidates = accountStoreCandidates(base, accountId)
                candidates.firstOrNull(::storeHasKeys) ?: candidates.first()
            } else if (suffix == "default" || suffix == "_") {
                base + suffix
            } else {
                return null
            }
        }
        if (!ArchivePaths.isSafeSegment(actualName)) return null
        return base to actualName
    }

    override fun readStore(rawName: String): StoreSnapshot? {
        checkCurrent()
        val (base, actualName) = resolveStore(rawName) ?: return null
        if (isBlockedStore(base, actualName)) return null
        val snapshot = keyValueSnapshot(actualName, base) ?: return null
        return ArchiveCodec.normalizeWrittenAt(rawName, snapshot)
    }

    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
        checkCurrent()
        val (base, actualName) = resolveStore(rawName)
            ?: error("无法映射存储：$rawName")
        check(!isBlockedStore(base, actualName)) { "不允许写入受保护或行存储：$rawName" }
        val store = keyValueStore(actualName)
        store.withFreshSnapshot {
            checkCurrent()
            store.putArchiveValue(actualName, key, value, at)
        }
    }

    override fun removeKey(rawName: String, key: String): Boolean {
        checkCurrent()
        val (base, actualName) = resolveStore(rawName) ?: return false
        if (ArchiveRedLines.isProtected(base) || isBlockedStore(base, actualName)) return false
        return attemptUnlessCancelled {
            val store = keyValueStore(actualName)
            store.withFreshSnapshot {
                checkCurrent()
                store.putArchiveValue(actualName, key, null, null)
            }
            true
        }.getOrDefault(false)
    }

    private fun ownerAccountForSuffix(suffix: String): String? =
        accountBySuffix[suffix] ?: "".takeIf { suffix == "default" }

    private fun scoreReportStoreName(suffix: String): String? =
        (ArchiveScoreReport.KEY + suffix).takeIf { ArchivePaths.isSafeSuffix(suffix) && ArchivePaths.isSafeSegment(it) }

    override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? {
        if (relPath == ArchiveRowFamilies.DOWNLOAD_TASKS_REL) return null
        if (ArchiveScoreReport.isFamily(relPath)) {
            val studentId = ArchiveScoreReport.studentIdOf(
                suffix,
                accountId ?: activeAccountProvider()?.takeIf { it.isNotBlank() },
            ) ?: return null
            return ArchiveScoreReport.endRelPath(studentId)
        }
        if (relPath.startsWith(AGENT_SESSIONS_PREFIX)) {
            if (ownerAccountForSuffix(suffix) == null) return null
            val name = relPath.removePrefix(AGENT_SESSIONS_PREFIX)
            return relPath.takeIf { isAgentSessionFileName(name) }
        }
        if (relPath.startsWith(SCHEDULE_PREFIX)) {
            if (ownerAccountForSuffix(suffix) == null) return null
            return relPath.takeIf { scheduleKeyOf(it) != null }
        }
        return when {
            suffix.isEmpty() && relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL -> relPath
            suffix.isEmpty() && relPath == ArchiveRowFamilies.JIAOCAI_SHELF_REL -> relPath
            else -> null
        }
    }

    override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? {
        if (relPath == ArchiveRowFamilies.DOWNLOAD_TASKS_REL) return null
        if (ArchiveScoreReport.isFamily(relPath)) {
            return ArchiveScoreReport.toCanonical(content, now())
        }
        val scheduleKey = scheduleKeyOf(relPath)
        if (scheduleKey != null && StoreLmsCache.isSnapshotKey(scheduleKey)) {
            val payload = attemptUnlessCancelled { Json.parseToJsonElement(content) }.getOrNull() ?: return null
            return if (StoreLmsCache.isActivitySnapshotKey(scheduleKey)) {
                StoreLmsCache.withoutTemporaryMedia(scheduleKey, payload).toString()
            } else {
                content
            }
        }
        return content
    }

    override fun readFile(suffix: String, relPath: String): String? {
        checkCurrent()
        if (relPath == ArchiveRowFamilies.DOWNLOAD_TASKS_REL) return null
        if (suffix.isEmpty() && relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL) return readAllCustomCourseRows()
        if (suffix.isEmpty() && relPath == ArchiveRowFamilies.JIAOCAI_SHELF_REL) return readNonLocalShelfRows()
        if (ArchiveScoreReport.isFamily(relPath)) {
            val studentId = ArchiveScoreReport.legacyStudentId(relPath) ?: return null
            val storeName = scoreReportStoreName(suffix) ?: return null
            return keyValueStore(storeName).getString(ArchiveScoreReport.desktopKey(studentId))
        }
        if (relPath.startsWith(AGENT_SESSIONS_PREFIX)) {
            val accountId = ownerAccountForSuffix(suffix) ?: return null
            val name = relPath.removePrefix(AGENT_SESSIONS_PREFIX)
            if (!isAgentSessionFileName(name)) return null
            return PhoneAgentFiles(accountId, ::isAlive).read(name)
        }
        val scheduleKey = scheduleKeyOf(relPath) ?: return null
        val accountId = ownerAccountForSuffix(suffix) ?: return null
        val raw = keyValueStore(scheduleNamespace(accountId)).getString(scheduleKey) ?: return null
        val sep = raw.indexOf('\n')
        return if (sep > 0 && raw.substring(0, sep).toLongOrNull()?.let { it >= 0 } == true) {
            raw.substring(sep + 1)
        } else {
            null
        }
    }

    override fun putFile(suffix: String, relPath: String, content: String) {
        checkCurrent()
        if (relPath == ArchiveRowFamilies.DOWNLOAD_TASKS_REL) return
        if (ArchiveScoreReport.isFamily(relPath)) {
            val studentId = ArchiveScoreReport.legacyStudentId(relPath)
                ?: error("成绩缓存路径缺少账号标识")
            val storeName = scoreReportStoreName(suffix)
                ?: error("成绩缓存存储名非法")
            keyValueStore(storeName).putStringDurably(ArchiveScoreReport.desktopKey(studentId), content)
            return
        }
        if (relPath.startsWith(AGENT_SESSIONS_PREFIX)) {
            val accountId = ownerAccountForSuffix(suffix)
                ?: error("会话目录后缀不可映射：$suffix")
            val name = relPath.removePrefix(AGENT_SESSIONS_PREFIX)
            require(isAgentSessionFileName(name)) { "非法的会话文件名" }
            PhoneAgentFiles(accountId, ::isAlive).replace(name, content)
            return
        }
        val scheduleKey = scheduleKeyOf(relPath)
            ?: error("不支持的文件条目：$relPath")
        val accountId = ownerAccountForSuffix(suffix)
            ?: error("课表目录后缀不可映射：$suffix")
        val clean = if (StoreLmsCache.isActivitySnapshotKey(scheduleKey)) {
            val payload = Json.parseToJsonElement(content)
            StoreLmsCache.withoutTemporaryMedia(scheduleKey, payload).toString()
        } else {
            content
        }
        keyValueStore(scheduleNamespace(accountId)).putStringDurably(scheduleKey, "${now()}\n$clean")
    }

    private fun customAvatarPath(suffix: String): String? {
        val accountId = accountBySuffix[suffix]?.takeIf { it.isNotBlank() } ?: return null
        val name = profileAvatarFileName(accountId, custom = true)
        return if (ArchivePaths.isSafeRelativePath(name)) "${Host.directory}/$name" else null
    }

    override fun binaryFileRelPath(relPath: String): String? =
        relPath.takeIf { it == ArchiveBinaryPaths.CUSTOM_AVATAR_REL }

    override fun readBinaryFile(suffix: String, relPath: String): ByteArray? {
        checkCurrent()
        if (relPath != ArchiveBinaryPaths.CUSTOM_AVATAR_REL) return null
        val path = customAvatarPath(suffix) ?: return null
        return readPrivateFile(path, MAX_CUSTOM_AVATAR_BYTES)
    }

    override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) {
        checkCurrent()
        require(relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL) { "不支持的二进制档案路径：$relPath" }
        require(bytes.size in 1..MAX_CUSTOM_AVATAR_BYTES) { "自定义头像大小不合法：${bytes.size}" }
        val path = customAvatarPath(suffix)
            ?: throw IllegalArgumentException("自定义头像后缀不可映射：$suffix")
        mobileAccounts.withIdentityLock {
            checkCurrent()
            replacePrivateFile(path, bytes)
        }
    }

    override fun supportsRowFamily(relPath: String): Boolean =
        relPath == ArchiveRowFamilies.CUSTOM_COURSES_REL || relPath == ArchiveRowFamilies.JIAOCAI_SHELF_REL

    override fun rowAccountPartition(): String = activeAccountProvider().orEmpty()

    override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
        checkCurrent()
        if (suffix.isNotEmpty() || !supportsRowFamily(relPath)) return false
        return attemptUnlessCancelled {
            val rows = Json.parseToJsonElement(content) as? JsonArray ?: return@attemptUnlessCancelled false
            val objects = rows.filterIsInstance<JsonObject>()
            when (relPath) {
                ArchiveRowFamilies.CUSTOM_COURSES_REL -> replaceCustomCourseRows(objects)
                ArchiveRowFamilies.JIAOCAI_SHELF_REL -> replaceJiaocaiShelfRows(objects)
                else -> return@attemptUnlessCancelled false
            }
            true
        }.getOrDefault(false)
    }

    override fun deleteRowFile(suffix: String, relPath: String): Boolean {
        checkCurrent()
        if (suffix.isNotEmpty() || !supportsRowFamily(relPath)) return false
        return attemptUnlessCancelled {
            when (relPath) {
                ArchiveRowFamilies.CUSTOM_COURSES_REL -> replaceCustomCourseRows(emptyList())
                ArchiveRowFamilies.JIAOCAI_SHELF_REL -> replaceJiaocaiShelfRows(emptyList())
                else -> return@attemptUnlessCancelled false
            }
            true
        }.getOrDefault(false)
    }

    override fun listFiles(suffix: String, family: String): List<String> {
        if (!isAlive()) return emptyList()
        if (family == "profile") {
            return customAvatarPath(suffix)?.takeIf(::privateFileExists)
                ?.let { listOf(ArchiveBinaryPaths.CUSTOM_AVATAR_REL) } ?: emptyList()
        }
        val accountId = ownerAccountForSuffix(suffix) ?: return emptyList()
        return when (family) {
            "agent_sessions" -> {
                val agentFiles = PhoneAgentFiles(accountId, ::isAlive)
                val entries = agentFiles.names().filter(::isAgentSessionFileName).map { AGENT_SESSIONS_PREFIX + it }
                val withIndex = if (agentFiles.read("index.json") != null) {
                    entries + (AGENT_SESSIONS_PREFIX + "index.json")
                } else {
                    entries - (AGENT_SESSIONS_PREFIX + "index.json")
                }
                withIndex.distinct().sorted()
            }
            "schedule" -> {
                val store = keyValueStore(scheduleNamespace(accountId))
                store.keys()
                    .filter { it != "custom_courses" && (ScheduleCache.isTimetableKey(it) || StoreLmsCache.isSnapshotKey(it)) }
                    .map { "$SCHEDULE_PREFIX$it.json" }
                    .sorted()
            }
            else -> emptyList()
        }
    }

    override fun removeFile(suffix: String, relPath: String): Boolean {
        checkCurrent()
        if (relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL) {
            val path = customAvatarPath(suffix) ?: return false
            return attemptUnlessCancelled {
                mobileAccounts.withIdentityLock {
                    checkCurrent()
                    removePrivateFile(path)
                }
            }.getOrDefault(false)
        }
        val accountId = ownerAccountForSuffix(suffix) ?: return false
        return attemptUnlessCancelled {
            when {
                relPath.startsWith(AGENT_SESSIONS_PREFIX) -> {
                    val name = relPath.removePrefix(AGENT_SESSIONS_PREFIX)
                    if (!isAgentSessionFileName(name)) return@attemptUnlessCancelled false
                    val agentFiles = PhoneAgentFiles(accountId, ::isAlive)
                    if (name == "index.json") agentFiles.removeIndexEntry() else agentFiles.remove(name)
                    true
                }
                ArchiveScoreReport.isFamily(relPath) -> {
                    val studentId = ArchiveScoreReport.legacyStudentId(relPath) ?: return@attemptUnlessCancelled false
                    val storeName = scoreReportStoreName(suffix) ?: return@attemptUnlessCancelled false
                    keyValueStore(storeName).putStringDurably(ArchiveScoreReport.desktopKey(studentId), null)
                    true
                }
                relPath.startsWith(SCHEDULE_PREFIX) -> {
                    val key = scheduleKeyOf(relPath) ?: return@attemptUnlessCancelled false
                    keyValueStore(scheduleNamespace(accountId)).putStringDurably(key, null)
                    true
                }
                else -> false
            }
        }.getOrDefault(false)
    }

    override fun writeRows(
        relPath: String,
        add: List<JsonObject>,
        replace: List<JsonObject>,
    ): RowsUndo {
        checkCurrent()
        return when (relPath) {
            ArchiveRowFamilies.DOWNLOAD_TASKS_REL -> RowsUndo.Snapshot(null)
            ArchiveRowFamilies.CUSTOM_COURSES_REL -> writeCustomCourseRows(add, replace)
            ArchiveRowFamilies.JIAOCAI_SHELF_REL -> writeJiaocaiShelfRows(add, replace)
            else -> error("不支持的行族：$relPath")
        }
    }

    override fun undoRows(relPath: String, undo: RowsUndo): Boolean = when (relPath) {
        ArchiveRowFamilies.DOWNLOAD_TASKS_REL -> true
        ArchiveRowFamilies.CUSTOM_COURSES_REL -> undoCustomCourseRows(undo)
        ArchiveRowFamilies.JIAOCAI_SHELF_REL -> undoJiaocaiShelfRows(undo)
        else -> false
    }

    private fun replaceCustomCourseRows(incoming: List<JsonObject>) {
        val byOwner = incoming.groupBy { it.textField("accountId").orEmpty() }
        for (owner in allowedOwners.sorted()) {
            checkCurrent()
            val ownerRows = byOwner[owner].orEmpty()
            val store = keyValueStore(scheduleNamespace(owner))
            mobileAccounts.withIdentityLock {
                checkCurrent()
                if (store is CollectionRows.Store && store.supportsRows(CUSTOM_COURSES_KEY)) {
                    store.editRows(CUSTOM_COURSES_KEY) {
                        val existing = mapRows(emptyList()) { it as? JsonObject }
                        existing.forEach { old ->
                            (old["id"] as? JsonPrimitive)?.let { delete(emptyList(), CollectionRows.id(it)) }
                        }
                        var nextId = 1L
                        val usedIds = mutableSetOf<Long>()
                        for (row in ownerRows) {
                            var id = (row["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()?.takeIf { it > 0L && it !in usedIds }
                            if (id == null) {
                                while (nextId in usedIds) nextId++
                                id = nextId++
                            }
                            usedIds += id
                            if (id >= nextId) nextId = id + 1L
                            upsert(emptyList(), JsonObject(row + ("id" to JsonPrimitive(id))))
                        }
                    }
                } else {
                    store.putStringDurably(CUSTOM_COURSES_KEY, JsonArray(ownerRows).takeIf { it.isNotEmpty() }?.toString())
                }
            }
        }
    }

    private fun replaceJiaocaiShelfRows(incoming: List<JsonObject>) {
        val safeIncoming = incoming.filterNot { it.ssno().isNullOrBlank() || it.isLocalShelfRow() }
        val store = keyValueStore(JIAOCAI_SHELF_STORE)
        if (store is CollectionRows.Store && store.supportsRows(SHELF_ROWS_KEY)) {
            store.editRows(SHELF_ROWS_KEY) {
                val existing = mapRows(emptyList()) { it as? JsonObject }
                existing.filterNot { it.isLocalShelfRow() }.forEach { old ->
                    old.ssno()?.let { ssno ->
                        delete(emptyList(), CollectionRows.id(ssno))
                        numericShelfId(ssno)?.let { delete(emptyList(), it) }
                    }
                }
                safeIncoming.forEach { row ->
                    row.ssno()?.let { ssno ->
                        delete(emptyList(), CollectionRows.id(ssno))
                        numericShelfId(ssno)?.let { delete(emptyList(), it) }
                    }
                    upsert(emptyList(), row)
                }
            }
        } else {
            val localRows = parseJsonArray(store.getString(SHELF_ROWS_KEY))
                .filterIsInstance<JsonObject>()
                .filter { it.isLocalShelfRow() }
            val merged = localRows + safeIncoming
            store.putStringDurably(SHELF_ROWS_KEY, JsonArray(merged).takeIf { it.isNotEmpty() }?.toString())
        }
    }

    private fun readAllCustomCourseRows(): String? {
        val rows = mutableListOf<JsonElement>()
        for (owner in allowedOwners.sorted()) {
            checkCurrent()
            val store = keyValueStore(scheduleNamespace(owner))
            rows += mobileAccounts.withIdentityLock {
                checkCurrent()
                if (store is CollectionRows.Store && store.supportsRows(CUSTOM_COURSES_KEY)) {
                    store.editRows(CUSTOM_COURSES_KEY) { mapRows(emptyList()) { it } }
                } else {
                    parseJsonArray(store.getString(CUSTOM_COURSES_KEY))
                }
            }
        }
        return JsonArray(rows).takeIf { it.isNotEmpty() }?.toString()
    }

    private fun writeCustomCourseRows(add: List<JsonObject>, replace: List<JsonObject>): RowsUndo {
        val addByOwner = add.groupBy { it.textField("accountId").orEmpty() }
        val replaceByOwner = replace.groupBy { it.textField("accountId").orEmpty() }
        val owners = (addByOwner.keys + replaceByOwner.keys).filter { it in allowedOwners }.sorted()
        val applied = mutableListOf<OwnerCoursesUndo>()
        try {
            for (owner in owners) {
                checkCurrent()
                val ownerAdd = addByOwner[owner].orEmpty()
                val ownerReplace = replaceByOwner[owner].orEmpty()
                if (ownerAdd.isEmpty() && ownerReplace.isEmpty()) continue
                val store = keyValueStore(scheduleNamespace(owner))
                val entry = mobileAccounts.withIdentityLock {
                    checkCurrent()
                    if (store is CollectionRows.Store && store.supportsRows(CUSTOM_COURSES_KEY)) {
                        store.editRows(CUSTOM_COURSES_KEY) {
                            val existing = mapRows(emptyList()) { it as? JsonObject }
                            val localByKey = existing.mapNotNull { row ->
                                ArchiveRowFamilies.businessKey(ArchiveRowFamilies.Family.CUSTOM_COURSES, row)?.let { it to row }
                            }.toMap()
                            val replacedOld = mutableListOf<JsonObject>()
                            for (incoming in ownerReplace) {
                                val key = ArchiveRowFamilies.businessKey(ArchiveRowFamilies.Family.CUSTOM_COURSES, incoming) ?: continue
                                val mine = localByKey[key] ?: continue
                                val oldId = mine["id"] as? JsonPrimitive ?: continue
                                replacedOld += mine
                                update(emptyList(), CollectionRows.id(oldId)) {
                                    JsonObject(incoming + ("id" to oldId))
                                }
                            }
                            var nextId = (existing.mapNotNull { it.textField("id")?.toLongOrNull() }.maxOrNull() ?: 0L) + 1L
                            val insertedIds = mutableListOf<Long>()
                            for (incoming in ownerAdd) {
                                while (find(emptyList(), CollectionRows.id(nextId)).isNotEmpty() ||
                                    find(emptyList(), CollectionRows.id(nextId.toString())).isNotEmpty()
                                ) {
                                    nextId++
                                }
                                val assigned = nextId++
                                append(emptyList(), JsonObject(incoming + ("id" to JsonPrimitive(assigned))))
                                insertedIds += assigned
                            }
                            OwnerCoursesUndo.Rows(owner, insertedIds, replacedOld)
                        }
                    } else {
                        val before = store.getString(CUSTOM_COURSES_KEY)
                        val updated = ArchiveRowFamilies.applyRows(
                            ArchiveRowFamilies.Family.CUSTOM_COURSES,
                            before,
                            ownerAdd,
                            ownerReplace,
                        )
                        store.putStringDurably(CUSTOM_COURSES_KEY, updated)
                        OwnerCoursesUndo.Raw(owner, before)
                    }
                }
                applied += entry
            }
            return PhoneCustomCoursesUndo(applied)
        } catch (failure: Throwable) {
            if (!undoCustomCourseRows(PhoneCustomCoursesUndo(applied))) {
                failure.addSuppressed(IllegalStateException("自建日程回滚不完整"))
            }
            throw failure
        }
    }

    private fun undoCustomCourseRows(undo: RowsUndo): Boolean {
        val batch = undo as? PhoneCustomCoursesUndo ?: return false
        var ok = true
        batch.entries.asReversed().forEach { entry ->
            val restored = attemptUnlessCancelled {
                val store = keyValueStore(scheduleNamespace(entry.owner))
                when (entry) {
                    is OwnerCoursesUndo.Rows -> {
                        val rowStore = store as CollectionRows.Store
                        rowStore.editRows(CUSTOM_COURSES_KEY) {
                            entry.insertedIds.forEach { id -> delete(emptyList(), CollectionRows.id(id)) }
                            entry.replacedRows.forEach { old -> upsert(emptyList(), old) }
                        }
                    }
                    is OwnerCoursesUndo.Raw -> {
                        store.putStringDurably(CUSTOM_COURSES_KEY, entry.before)
                    }
                }
                true
            }.getOrDefault(false)
            if (!restored) ok = false
        }
        return ok
    }

    private fun readNonLocalShelfRows(): String? {
        val store = keyValueStore(JIAOCAI_SHELF_STORE)
        val rows = if (store is CollectionRows.Store && store.supportsRows(SHELF_ROWS_KEY)) {
            store.editRows(SHELF_ROWS_KEY) {
                mapRows(emptyList()) { element ->
                    (element as? JsonObject)?.takeUnless { it.isLocalShelfRow() }
                }
            }
        } else {
            parseJsonArray(store.getString(SHELF_ROWS_KEY))
                .filterIsInstance<JsonObject>()
                .filterNot { it.isLocalShelfRow() }
        }
        return JsonArray(rows).takeIf { it.isNotEmpty() }?.toString()
    }

    private fun writeJiaocaiShelfRows(add: List<JsonObject>, replace: List<JsonObject>): RowsUndo {
        val safeAdd = add.filterNot { it.ssno().isNullOrBlank() || it.isLocalShelfRow() }
        val safeReplace = replace.filterNot { it.ssno().isNullOrBlank() || it.isLocalShelfRow() }
        val store = keyValueStore(JIAOCAI_SHELF_STORE)
        return if (store is CollectionRows.Store && store.supportsRows(SHELF_ROWS_KEY)) {
            store.editRows(SHELF_ROWS_KEY) {
                val existing = mapRows(emptyList()) { it as? JsonObject }
                val localBySsno = existing.mapNotNull { row -> row.ssno()?.let { it to row } }.toMap()
                val replaced = mutableListOf<JsonObject>()
                for (incoming in safeReplace) {
                    val ssno = incoming.ssno() ?: continue
                    val old = localBySsno[ssno] ?: continue
                    if (old.isLocalShelfRow()) continue
                    replaced += old
                    numericShelfId(ssno)?.let { delete(emptyList(), it) }
                    upsert(emptyList(), incoming)
                }
                val inserted = mutableListOf<String>()
                for (incoming in safeAdd) {
                    val ssno = incoming.ssno() ?: continue
                    if (ssno in localBySsno) continue
                    upsert(emptyList(), incoming)
                    inserted += ssno
                }
                PhoneShelfUndo(inserted, replaced)
            }
        } else {
            val before = store.getString(SHELF_ROWS_KEY)
            val updated = ArchiveRowFamilies.applyRows(
                ArchiveRowFamilies.Family.JIAOCAI_SHELF,
                before,
                safeAdd,
                safeReplace,
            )
            store.putStringDurably(SHELF_ROWS_KEY, updated)
            RowsUndo.Snapshot(before)
        }
    }

    private fun undoJiaocaiShelfRows(undo: RowsUndo): Boolean = attemptUnlessCancelled {
        val store = keyValueStore(JIAOCAI_SHELF_STORE)
        when (undo) {
            is PhoneShelfUndo -> {
                val rowStore = store as CollectionRows.Store
                rowStore.editRows(SHELF_ROWS_KEY) {
                    undo.insertedSsnos.forEach { ssno ->
                        delete(emptyList(), CollectionRows.id(ssno))
                        numericShelfId(ssno)?.let { delete(emptyList(), it) }
                    }
                    undo.replacedRows.forEach { old ->
                        old.ssno()?.let { ssno ->
                            delete(emptyList(), CollectionRows.id(ssno))
                            numericShelfId(ssno)?.let { delete(emptyList(), it) }
                        }
                        upsert(emptyList(), old)
                    }
                }
                true
            }
            is RowsUndo.Snapshot -> {
                store.putStringDurably(SHELF_ROWS_KEY, undo.before)
                true
            }
            else -> false
        }
    }.getOrDefault(false)

    private fun numericShelfId(ssno: String): String? = ssno.takeIf(JSON_NUMBER::matches)?.let {
        attemptUnlessCancelled { CollectionRows.id(Json.parseToJsonElement(it) as JsonPrimitive) }.getOrNull()
    }

    private companion object {
        const val CUSTOM_COURSES_KEY = "custom_courses"
        const val JIAOCAI_SHELF_STORE = "jiaocai1_shelf"
        const val SHELF_ROWS_KEY = "rows"
        val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")
    }
}

private sealed interface OwnerCoursesUndo {
    val owner: String

    data class Rows(
        override val owner: String,
        val insertedIds: List<Long>,
        val replacedRows: List<JsonObject>,
    ) : OwnerCoursesUndo

    data class Raw(
        override val owner: String,
        val before: String?,
    ) : OwnerCoursesUndo
}

private class PhoneCustomCoursesUndo(val entries: List<OwnerCoursesUndo>) : RowsUndo

private class PhoneShelfUndo(
    val insertedSsnos: List<String>,
    val replacedRows: List<JsonObject>,
) : RowsUndo

private fun JsonObject.textField(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.ssno(): String? = textField("ssno")

private fun JsonObject.isLocalShelfRow(): Boolean = ssno()?.let(::isLocalPdfSsno) == true

private fun parseJsonArray(raw: String?): List<JsonElement> {
    if (raw.isNullOrBlank()) return emptyList()
    return attemptUnlessCancelled { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull().orEmpty()
}
