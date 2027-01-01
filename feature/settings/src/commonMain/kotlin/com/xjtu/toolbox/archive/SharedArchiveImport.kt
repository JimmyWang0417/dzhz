package com.xjtu.toolbox.archive

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.profile.reloadPersonalSettings
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 跨平台已导入档案身份账本。 */
interface ArchiveImportLedger {
    fun contains(identity: String): Boolean
    fun record(identity: String)
}

/** 基于 [KeyValueStore] 的已导入身份账本（使用 JSON 数组保存，避免身份字符串含换行符造成歧义）。 */
class KeyValueArchiveImportLedger(
    private val store: KeyValueStore,
    private val key: String = SharedArchiveImport.KEY_IDENTITIES,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
) : ArchiveImportLedger {

    init {
        require(maxEntries > 0) { "maxEntries 必须大于 0" } // l10n-ignore — 内部诊断
    }

    override fun contains(identity: String): Boolean = store.withFreshSnapshot {
        identity in readEntries()
    }

    override fun record(identity: String) {
        if (identity.isBlank()) return
        store.withFreshSnapshot {
            val current = readEntries()
            if (identity in current) return@withFreshSnapshot
            val next = (current + identity).takeLast(maxEntries)
            store.putStringDurably(key, AppJson.encodeToString(next))
        }
    }

    private fun readEntries(): List<String> {
        val raw = store.getString(key)?.takeIf { it.isNotBlank() } ?: return emptyList()
        return runCatching { AppJson.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 500
    }
}

/**
 * 共享（KMP）全量存档导入编排：ZIP 读取 → 自校验 → 账本幂等 → 行数组预检 →
 * 按 `MERGE` / `MIRROR` 规划差异 → 逐步落地并在任一步骤失败或会话切换时回滚 → 记录账本。
 */
object SharedArchiveImport {
    const val LEDGER_STORE = "archive_import_ledger"
    const val KEY_IDENTITIES = "imported_identities"
    const val MAX_ZIP_ENTRIES = 2_000
    const val MAX_ZIP_TOTAL_BYTES = 64L * 1024 * 1024
    const val MAX_ARCHIVE_TEXT_BYTES = 32L * 1024 * 1024

    /** 档案唯一身份：与 Android / 桌面端保持同一口径。 */
    fun identityOf(manifest: ArchiveManifest): String =
        "${manifest.createdAt}|${manifest.createdBy}|${manifest.version}"

    /** 这份档案是否已经记在账本里。 */
    fun alreadyImported(ledger: ArchiveImportLedger?, identity: String): Boolean =
        ledger?.contains(identity) == true

    /**
     * 安全解包存档 ZIP 中的全部文本条目（先校验全包目录、路径安全性与总解压预算，再严格按 UTF-8 解码）。
     * 仅提取标准存档路径与 `optional/appearance.json`，不写入磁盘。
     */
    fun readZipEntries(
        bytes: ByteArray,
        codec: BoundedZip.Codec,
        maxEntries: Int = MAX_ZIP_ENTRIES,
        maxTotalBytes: Long = MAX_ZIP_TOTAL_BYTES,
        maxTextBytes: Long = MAX_ARCHIVE_TEXT_BYTES,
    ): Map<String, String> {
        val zip = BoundedZip(bytes, maxEntries, maxTotalBytes, codec)
        var totalBytes = 0L
        var textBytes = 0L
        val selected = mutableListOf<String>()
        for (name in zip.names) {
            val isDir = name.endsWith("/")
            val normalized = if (isDir) name.removeSuffix("/") else name
            require(ArchivePaths.isSafeRelativePath(normalized)) { SettingsStrings.current.zipIllegalPath }
            val size = zip.size(name)
            totalBytes += size
            require(totalBytes <= maxTotalBytes) { SettingsStrings.current.sharedArchiveImportExtractedArchiveExceedsSizeLimit }
            if (isDir || !isArchiveTextEntry(name)) continue
            textBytes += size
            require(textBytes <= maxTextBytes) { SettingsStrings.current.sharedArchiveImportArchiveTextExceedsSizeLimit }
            selected += name
        }
        return selected.associateWith { name -> readUtf8Entry(zip, name) }
    }

    /** 第一步：校验并规划差异，端内零写入。 */
    fun plan(
        entries: Map<String, String>,
        mode: ArchiveImportMode = ArchiveImportMode.MERGE,
        ledger: ArchiveImportLedger? = null,
        skippedRowFamilies: Set<ArchiveRowFamilies.Family> = emptySet(),
        skipCredentialStores: Boolean = false,
        skipLocalPdfShelfRows: Boolean = true,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    ): SharedArchivePlanOutcome {
        val rawSource = archiveSourceOf(entries)
        val validated = StoreArchive.inspect(rawSource)
        if (validated is ArchiveInspection.Failed) return SharedArchivePlanOutcome.Failed(validated.reason)
        val manifest = (validated as ArchiveInspection.Ok).manifest

        val identity = identityOf(manifest)
        if (alreadyImported(ledger, identity)) return SharedArchivePlanOutcome.AlreadyImported(identity)

        val prepared = filterEntries(entries, skippedRowFamilies, skipCredentialStores, skipLocalPdfShelfRows)
        checkRows(prepared.entries)?.let { return SharedArchivePlanOutcome.Failed(it) }
        val target = targetOf(manifest)
        val planned = StoreArchive.plan(
            archiveSourceOf(prepared.entries), target, mode, allowCredentials = !skipCredentialStores,
        )
        return when (planned) {
            is ArchivePlanOutcome.Failed -> SharedArchivePlanOutcome.Failed(planned.reason)
            is ArchivePlanOutcome.Ok -> {
                val adjustedDiff = adjustDiff(
                    diff = planned.plan.diff,
                    skippedRowFiles = prepared.skippedRowFiles,
                    skippedLocalPdfs = prepared.skippedLocalPdfs,
                )
                val adjustedPlan = if (adjustedDiff == planned.plan.diff) {
                    planned.plan
                } else {
                    ArchiveImportPlan(planned.plan.mode, adjustedDiff, planned.plan.steps)
                }
                SharedArchivePlanOutcome.Planned(identity, adjustedPlan, target, ledger)
            }
        }
    }

    /**
     * 第二步：执行已规划的导入步骤。任一步骤抛错或 [current] 变为 false 时，立即按逆序回滚已执行的修改。
     * 全部成功后尽力写入账本（账本写入失败不回滚已提交的用户数据）。
     */
    fun apply(
        planned: SharedArchivePlanOutcome.Planned,
        current: () -> Boolean = { true },
    ): SharedArchiveImportOutcome {
        if (!current()) return SharedArchiveImportOutcome.Failed(SettingsStrings.current.sharedArchiveImportAccountSessionChangedLocalData)

        val plan = planned.plan
        val target = planned.target
        val additions = plan.steps.filterIsInstance<ArchiveImportStep.PutKey>().filter { it.fillOnly }
        if (additions.isNotEmpty()) {
            val local = try {
                target.readStore(additions.first().rawName)?.keys.orEmpty()
            } catch (_: Exception) {
                return SharedArchiveImportOutcome.Failed(SettingsStrings.current.sharedArchiveImportCannotVerifyLocalAppearanceSettings)
            }
            if (additions.any { AppearanceImport.conflicts(it.key, it.value, local) }) {
                return SharedArchiveImportOutcome.Failed(SettingsStrings.current.sharedArchiveImportLocalAppearanceSettingsChangedPreview)
            }
        }

        val undo = mutableListOf<ArchiveUndo>()
        var keysWritten = 0
        var keysKept = plan.diff.keysKept
        var keysDeleted = 0
        var filesWritten = 0
        var filesDeleted = 0
        var filesSkipped = plan.diff.filesSkipped

        for (step in plan.steps) {
            if (!current()) {
                return failedWithRollback(SettingsStrings.current.sharedArchiveImportAccountSessionChanged, undo, target)
            }
            val failure = runCatching {
                when (step) {
                    is ArchiveImportStep.PutKey -> {
                        val before = target.readStore(step.rawName)
                        val old = before?.keys?.get(step.key)
                        check(!step.fillOnly || old == null) { SettingsStrings.current.sharedArchiveImportLocalAppearanceSettingsChanged }
                        undo += if (old == null) {
                            ArchiveUndo.RemoveKey(step.rawName, step.key)
                        } else {
                            ArchiveUndo.RestoreKey(step.rawName, step.key, old, before.writtenAt[step.key])
                        }
                        target.putKey(step.rawName, step.key, step.value, step.at)
                        keysWritten++
                    }
                    is ArchiveImportStep.RemoveKey -> {
                        val before = target.readStore(step.rawName)
                        val old = before?.keys?.get(step.key)
                        if (target.removeKey(step.rawName, step.key)) {
                            keysDeleted++
                            if (old != null) {
                                undo += ArchiveUndo.RestoreKey(
                                    step.rawName,
                                    step.key,
                                    old,
                                    before.writtenAt[step.key],
                                )
                            }
                        } else {
                            keysKept++
                        }
                    }
                    is ArchiveImportStep.PutFile -> {
                        val old = target.readFile(step.suffix, step.relPath)
                        undo += if (old == null) {
                            ArchiveUndo.RemoveFile(step.suffix, step.relPath)
                        } else {
                            ArchiveUndo.RestoreFile(step.suffix, step.relPath, old)
                        }
                        target.putFile(step.suffix, step.relPath, step.content)
                        filesWritten++
                    }
                    is ArchiveImportStep.PutBinaryFile -> {
                        val old = target.readBinaryFile(step.suffix, step.relPath)
                        undo += if (old == null) {
                            ArchiveUndo.RemoveFile(step.suffix, step.relPath)
                        } else {
                            ArchiveUndo.RestoreBinaryFile(step.suffix, step.relPath, old.copyOf())
                        }
                        target.putBinaryFile(step.suffix, step.relPath, step.bytes)
                        filesWritten++
                    }
                    is ArchiveImportStep.RemoveFile -> {
                        if (ArchiveBinaryPaths.isBinaryRelPath(step.relPath)) {
                            val old = target.readBinaryFile(step.suffix, step.relPath)
                            if (old != null && target.removeFile(step.suffix, step.relPath)) {
                                filesDeleted++
                                undo += ArchiveUndo.RestoreBinaryFile(step.suffix, step.relPath, old.copyOf())
                            } else {
                                filesSkipped++
                            }
                        } else {
                            val old = target.readFile(step.suffix, step.relPath)
                            if (old != null && target.removeFile(step.suffix, step.relPath)) {
                                filesDeleted++
                                undo += ArchiveUndo.RestoreFile(step.suffix, step.relPath, old)
                            } else {
                                filesSkipped++
                            }
                        }
                    }
                    is ArchiveImportStep.WriteRows -> {
                        undo += target.writeRowsForImport(step)
                    }
                }
            }.exceptionOrNull()

            if (failure != null) {
                return failedWithRollback(describe(step), undo, target)
            }
            if (!current()) {
                return failedWithRollback(SettingsStrings.current.sharedArchiveImportAccountSessionChanged, undo, target)
            }
        }

        if (!current()) {
            return failedWithRollback(SettingsStrings.current.sharedArchiveImportAccountSessionChanged, undo, target)
        }
        // 账本写入失败不影响已提交的用户数据，后续再导仍会由业务身份/时间戳去重。
        runCatching { planned.ledger?.record(planned.identity) }
        reloadPersonalSettings()
        return SharedArchiveImportOutcome.Imported(
            identity = planned.identity,
            result = ImportResult.Ok(
                keysWritten = keysWritten,
                keysKept = keysKept,
                filesWritten = filesWritten,
                filesSkipped = filesSkipped,
                keysDeleted = keysDeleted,
                filesDeleted = filesDeleted,
                rows = plan.diff.rows,
            ),
        )
    }

    /** 规划并立即执行（无交互场景或单元测试便利入口）。 */
    fun run(
        entries: Map<String, String>,
        mode: ArchiveImportMode = ArchiveImportMode.MERGE,
        ledger: ArchiveImportLedger? = null,
        skippedRowFamilies: Set<ArchiveRowFamilies.Family> = emptySet(),
        skipCredentialStores: Boolean = false,
        skipLocalPdfShelfRows: Boolean = true,
        current: () -> Boolean = { true },
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    ): SharedArchiveImportOutcome = when (
        val planned = plan(
            entries = entries,
            mode = mode,
            ledger = ledger,
            skippedRowFamilies = skippedRowFamilies,
            skipCredentialStores = skipCredentialStores,
            skipLocalPdfShelfRows = skipLocalPdfShelfRows,
            targetOf = targetOf,
        )
    ) {
        is SharedArchivePlanOutcome.Planned -> apply(planned, current)
        is SharedArchivePlanOutcome.AlreadyImported -> SharedArchiveImportOutcome.AlreadyImported(planned.identity)
        is SharedArchivePlanOutcome.Failed -> SharedArchiveImportOutcome.Failed(planned.reason)
    }

    private data class FilteredEntries(
        val entries: Map<String, String>,
        val skippedRowFiles: Int,
        val skippedLocalPdfs: Int,
    )

    private fun filterEntries(
        entries: Map<String, String>,
        skippedRowFamilies: Set<ArchiveRowFamilies.Family>,
        skipCredentialStores: Boolean,
        skipLocalPdfShelfRows: Boolean,
    ): FilteredEntries {
        var skippedRowFiles = 0
        var skippedLocalPdfs = 0
        val out = linkedMapOf<String, String>()
        entries.forEach { (path, content) ->
            if (skipCredentialStores) {
                val base = ArchivePaths.parseStorePath(path)?.first
                if (base != null && ArchiveRegistry.isCredential(base)) return@forEach
            }
            val parsedFile = ArchivePaths.parseFilePath(path)
            if (parsedFile != null) {
                val (relPath, suffix) = parsedFile
                val family = ArchiveRowFamilies.of(relPath)
                if (family != null && family in skippedRowFamilies) {
                    skippedRowFiles++
                    return@forEach
                }
                if (skipLocalPdfShelfRows && suffix.isEmpty() && family == ArchiveRowFamilies.Family.JIAOCAI_SHELF) {
                    val array = runCatching { AppJson.parseToJsonElement(content) as? JsonArray }.getOrNull()
                    if (array != null) {
                        val filtered = array.filterNot { element ->
                            val ssno = (element as? JsonObject)?.get("ssno") as? JsonPrimitive
                            ssno?.contentOrNull?.let(::isLocalPdfSsno) == true
                        }
                        if (filtered.size != array.size) {
                            skippedLocalPdfs += array.size - filtered.size
                            out[path] = JsonArray(filtered).toString()
                            return@forEach
                        }
                    }
                }
            }
            out[path] = content
        }
        return FilteredEntries(out, skippedRowFiles, skippedLocalPdfs)
    }

    private fun adjustDiff(
        diff: ArchiveImportDiff,
        skippedRowFiles: Int,
        skippedLocalPdfs: Int,
    ): ArchiveImportDiff {
        var next = if (skippedRowFiles > 0) {
            diff.copy(filesSkipped = diff.filesSkipped + skippedRowFiles)
        } else {
            diff
        }
        if (skippedLocalPdfs > 0) {
            val family = ArchiveRowFamilies.Family.JIAOCAI_SHELF
            val existing = next.rows.firstOrNull { it.family == family }
            val rows = if (existing != null) {
                next.rows.map { row ->
                    if (row.family == family) row.copy(skipped = row.skipped + skippedLocalPdfs) else row
                }
            } else {
                next.rows + RowFamilyChange(family, added = 0, replaced = 0, unchanged = 0, skipped = skippedLocalPdfs)
            }
            next = next.copy(rows = rows)
        }
        return next
    }

    private fun checkRows(entries: Map<String, String>): String? {
        entries.forEach { (path, content) ->
            val (relPath, suffix) = ArchivePaths.parseFilePath(path) ?: return@forEach
            if (suffix.isNotEmpty() || ArchiveRowFamilies.of(relPath) == null) return@forEach
            val parsed = runCatching { AppJson.parseToJsonElement(content) as? JsonArray }.getOrNull()
            if (parsed == null) return SettingsStrings.current.sharedArchiveImportCannotDecodeExpectedJsonArray(path)
        }
        return null
    }

    private fun failedWithRollback(
        reason: String,
        undo: List<ArchiveUndo>,
        target: ArchiveImportTarget,
    ): SharedArchiveImportOutcome.Failed {
        val unrestored = rollback(undo, target)
        if (unrestored != 0) reloadPersonalSettings()
        val tail = if (unrestored == 0) {
            SettingsStrings.current.archiveRollbackAll
        } else {
            SettingsStrings.current.archiveRollbackPartial(unrestored)
        }
        return SharedArchiveImportOutcome.Failed(SettingsStrings.current.archiveApplyFailed(reason, tail))
    }

    private fun rollback(undo: List<ArchiveUndo>, target: ArchiveImportTarget): Int {
        var unrestored = 0
        undo.asReversed().forEach { op ->
            val restored = runCatching {
                when (op) {
                    is ArchiveUndo.RestoreKey -> {
                        target.putKey(op.rawName, op.key, op.value, op.at)
                        true
                    }
                    is ArchiveUndo.RemoveKey ->
                        target.removeKey(op.rawName, op.key) ||
                            target.readStore(op.rawName)?.keys?.containsKey(op.key) != true
                    is ArchiveUndo.RestoreFile -> {
                        target.putFile(op.suffix, op.relPath, op.content)
                        true
                    }
                    is ArchiveUndo.RestoreBinaryFile -> {
                        target.putBinaryFile(op.suffix, op.relPath, op.bytes)
                        true
                    }
                    is ArchiveUndo.RemoveFile ->
                        target.removeFile(op.suffix, op.relPath) ||
                            target.readFile(op.suffix, op.relPath) == null &&
                            target.readBinaryFile(op.suffix, op.relPath) == null
                    is ArchiveUndo.Rows -> op.restore(target)
                }
            }.getOrDefault(false)
            if (!restored) unrestored++
        }
        return unrestored
    }

    private fun describe(step: ArchiveImportStep): String = when (step) {
        is ArchiveImportStep.PutKey -> SettingsStrings.current.archiveStepPutKey(step.rawName, step.key)
        is ArchiveImportStep.RemoveKey -> SettingsStrings.current.archiveStepRemoveKey(step.rawName, step.key)
        is ArchiveImportStep.PutFile -> SettingsStrings.current.archiveStepPutFile(step.relPath)
        is ArchiveImportStep.PutBinaryFile -> SettingsStrings.current.archiveStepPutFile(step.relPath)
        is ArchiveImportStep.RemoveFile -> SettingsStrings.current.archiveStepRemoveFile(step.relPath)
        is ArchiveImportStep.WriteRows -> SettingsStrings.current.archiveStepWriteRows(step.relPath)
    }

    private fun isArchiveTextEntry(name: String): Boolean =
        name == "manifest.json" ||
            name == AppearanceImport.optionalPath ||
            ArchivePaths.parseStorePath(name) != null ||
            ArchivePaths.parseFilePath(name)?.let { (relPath, _) -> !ArchiveBinaryPaths.isBinaryRelPath(relPath) } == true

    private fun readUtf8Entry(zip: BoundedZip, name: String): String {
        val content = ByteArray(zip.size(name))
        var offset = 0
        zip.read(name) { chunk, count ->
            chunk.copyInto(content, offset, 0, count)
            offset += count
        }
        return try {
            content.decodeToString(throwOnInvalidSequence = true)
        } catch (error: CharacterCodingException) {
            throw IllegalArgumentException(SettingsStrings.current.sharedArchiveImportArchiveContainsInvalidUtfText, error)
        }
    }
}

/** [SharedArchiveImport.plan] 的结果（端内零改动）。 */
sealed interface SharedArchivePlanOutcome {
    data class Planned(
        val identity: String,
        val plan: ArchiveImportPlan,
        val target: ArchiveImportTarget,
        val ledger: ArchiveImportLedger?,
    ) : SharedArchivePlanOutcome

    data class AlreadyImported(val identity: String) : SharedArchivePlanOutcome

    data class Failed(val reason: String) : SharedArchivePlanOutcome
}

/** [SharedArchiveImport.apply] / [SharedArchiveImport.run] 的结果。 */
sealed interface SharedArchiveImportOutcome {
    data class Imported(val identity: String, val result: ImportResult.Ok) : SharedArchiveImportOutcome
    data class AlreadyImported(val identity: String) : SharedArchiveImportOutcome
    data class Failed(val reason: String) : SharedArchiveImportOutcome
}
