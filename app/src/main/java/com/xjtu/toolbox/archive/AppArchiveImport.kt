package com.xjtu.toolbox.archive

import android.content.Context
import java.io.File
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * `:app` 侧的导入编排：自校验 → 「已经导过」→ 行数组预检 → 算差异 →（用户确认 / 启动队列）落地 → 记进已导入清单。
 *
 * 「已经导过」只认 [ledger] 清单（一行一个档案身份）；旧版本写在档案旁边的 `.imported` 标记照旧认。
 * 清单写失败不影响结果：行族按业务身份合并、设置按时间戳仲裁，同一份档案再导一次也不会重复写。
 */
object AppArchiveImport {

    /** 旧版本的标记文件名（目录形态写进目录里，zip 形态写它旁边）。只读不写。 */
    const val MARKER_NAME = ".imported"

    private const val MARKER_SUFFIX = ".imported"

    /** 旧版本那份档案的标记文件。 */
    fun markerFileFor(archive: File): File =
        if (archive.isDirectory) File(archive, MARKER_NAME) else File(archive.parentFile, archive.name + MARKER_SUFFIX)

    /** 档案的身份：同一份档案再导入一次要被认出来（导入幂等）。 */
    fun identityOf(manifest: ArchiveManifest): String =
        "${manifest.createdAt}|${manifest.createdBy}|${manifest.version}"

    /** 旧标记里记着的身份（第一行）；没有标记 / 读不出来 ⇒ null。 */
    fun readMarkerIdentity(marker: File): String? =
        if (!marker.isFile) null
        else runCatching { marker.readText().lineSequence().firstOrNull() }.getOrNull()

    /** 这份档案导过没有：清单里有，或旧版本在它旁边留了标记。 */
    fun alreadyImported(ledger: File, archive: File, identity: String): Boolean =
        runCatching { ledger.isFile && ledger.readLines().any { it == identity } }.getOrDefault(false) ||
            readMarkerIdentity(markerFileFor(archive)) == identity

    /** 跑一次默认档导入（启动队列用）。 */
    fun run(
        archive: File,
        entries: Map<String, String>,
        ledger: File,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    ): ArchiveImportOutcome = when (val planned = plan(archive, entries, ArchiveImportMode.MERGE, ledger, targetOf)) {
        is AppArchivePlanOutcome.Planned -> apply(planned)
        is AppArchivePlanOutcome.AlreadyImported -> ArchiveImportOutcome.AlreadyImported(planned.archive, planned.identity)
        is AppArchivePlanOutcome.Failed -> ArchiveImportOutcome.Failed(planned.reason)
    }

    /** 跑一次二进制档案默认档导入（含自定义头像）。 */
    fun runBytes(
        archive: File,
        entries: Map<String, ByteArray>,
        ledger: File,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    ): ArchiveImportOutcome = when (val planned = planBytes(archive, entries, ArchiveImportMode.MERGE, ledger, targetOf)) {
        is AppArchivePlanOutcome.Planned -> apply(planned)
        is AppArchivePlanOutcome.AlreadyImported -> ArchiveImportOutcome.AlreadyImported(planned.archive, planned.identity)
        is AppArchivePlanOutcome.Failed -> ArchiveImportOutcome.Failed(planned.reason)
    }

    /** 第一步：算差异，**端内一个字节不动**。拿到的 [AppArchivePlanOutcome.Planned] 给用户看，确认后交给 [apply]。 */
    fun plan(
        archive: File,
        entries: Map<String, String>,
        mode: ArchiveImportMode,
        ledger: File,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
        allowCredentials: Boolean = true,
    ): AppArchivePlanOutcome = planWithSource(
        archive = archive,
        source = archiveSourceOf(entries),
        mode = mode,
        ledger = ledger,
        allowCredentials = allowCredentials,
        precheckRows = { checkRows(entries) },
        targetOf = targetOf,
    )

    /** 二进制档案第一步：支持自定义头像等二进制条目，其余与 [plan] 一致。 */
    fun planBytes(
        archive: File,
        entries: Map<String, ByteArray>,
        mode: ArchiveImportMode,
        ledger: File,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
        allowCredentials: Boolean = true,
    ): AppArchivePlanOutcome = planWithSource(
        archive = archive,
        source = archiveSourceOfBytes(entries),
        mode = mode,
        ledger = ledger,
        allowCredentials = allowCredentials,
        precheckRows = { checkRowsBytes(entries) },
        targetOf = targetOf,
    )

    /** 远端 ZIP 预览：走 [ArchiveIo.unzipBytes] 有界解压与路径校验，不改本地数据也不查本地已导入清单。 */
    fun planZipBytes(
        context: Context,
        zipBytes: ByteArray,
        mode: ArchiveImportMode,
        allowCredentials: Boolean = true,
    ): ArchivePlanOutcome = planZipBytesWithAccounts(context, zipBytes, mode, allowCredentials).first

    /** 远端 ZIP 预览并带回档案账号列表，避免落地阶段重复解压。 */
    internal fun planZipBytesWithAccounts(
        context: Context,
        zipBytes: ByteArray,
        mode: ArchiveImportMode,
        allowCredentials: Boolean = true,
    ): Pair<ArchivePlanOutcome, List<String>> {
        if (zipBytes.isEmpty()) return ArchivePlanOutcome.Failed(AppStrings.current.archiveEmptyZip) to emptyList()
        val entries = runCatching { ArchiveIo.unzipBytes(zipBytes) }.getOrElse {
            return ArchivePlanOutcome.Failed(AppStrings.current.archiveUnreadable(it.message ?: it::class.simpleName.orEmpty())) to emptyList()
        }
        val source = archiveSourceOfBytes(entries)
        val validated = StoreArchive.inspect(source)
        if (validated is ArchiveInspection.Failed) return ArchivePlanOutcome.Failed(validated.reason) to emptyList()
        val manifest = (validated as ArchiveInspection.Ok).manifest
        checkRowsBytes(entries)?.let { return ArchivePlanOutcome.Failed(it) to emptyList() }
        val accountIds = manifest.accounts.map { it.accountId }
        val target = AppArchiveImportTarget.of(context, archiveAccountIds = accountIds)
        return StoreArchive.plan(source, target, mode, allowCredentials) to accountIds
    }

    /** 远端计划落地：复用 [AppArchiveImportTarget.of]。 */
    fun applyPlan(
        context: Context,
        plan: ArchiveImportPlan,
        archiveAccountIds: List<String> = emptyList(),
    ): ImportResult = StoreArchive.apply(
        plan,
        AppArchiveImportTarget.of(context, archiveAccountIds = archiveAccountIds),
    )

    private fun planWithSource(
        archive: File,
        source: ArchiveSource,
        mode: ArchiveImportMode,
        ledger: File,
        allowCredentials: Boolean,
        precheckRows: () -> String?,
        targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    ): AppArchivePlanOutcome {
        val validated = StoreArchive.inspect(source)
        if (validated is ArchiveInspection.Failed) return AppArchivePlanOutcome.Failed(validated.reason)
        val manifest = (validated as ArchiveInspection.Ok).manifest

        val identity = identityOf(manifest)
        if (alreadyImported(ledger, archive, identity)) return AppArchivePlanOutcome.AlreadyImported(archive, identity)

        precheckRows()?.let { return AppArchivePlanOutcome.Failed(it) }

        val target = targetOf(manifest)
        return when (val planned = StoreArchive.plan(source, target, mode, allowCredentials)) {
            is ArchivePlanOutcome.Failed -> AppArchivePlanOutcome.Failed(planned.reason)
            is ArchivePlanOutcome.Ok -> AppArchivePlanOutcome.Planned(archive, identity, planned.plan, target, ledger)
        }
    }

    /** 第二步：把算好的差异落地（失败时共享层已撤回这次写下的内容），成了就记进清单。 */
    fun apply(planned: AppArchivePlanOutcome.Planned): ArchiveImportOutcome =
        when (val result = StoreArchive.apply(planned.plan, planned.target)) {
            is ImportResult.Failed -> ArchiveImportOutcome.Failed(result.reason)
            is ImportResult.Ok -> {
                // 记不上也不要紧（见类 KDoc），数据已经写好了，结果照实报
                runCatching {
                    planned.ledger.parentFile?.mkdirs()
                    planned.ledger.appendText(planned.identity + "\n")
                }
                ArchiveImportOutcome.Imported(planned.archive, planned.identity, result)
            }
        }

    /** Room 三族的行数组预检：不是 JSON 行数组 ⇒ 一句明确的原因（写第一笔之前就停住）。 */
    private fun checkRows(entries: Map<String, String>): String? {
        entries.forEach { (path, content) ->
            val (relPath, _) = ArchivePaths.parseFilePath(path) ?: return@forEach
            val failure = runCatching { RoomArchiveFamilies.checkRows(relPath, content) }.exceptionOrNull()
                ?: return@forEach
            return AppStrings.current.archiveEntryUnreadable(path, failure.message ?: failure::class.simpleName.orEmpty())
        }
        return null
    }

    private fun checkRowsBytes(entries: Map<String, ByteArray>): String? {
        entries.forEach { (path, bytes) ->
            val (relPath, _) = ArchivePaths.parseFilePath(path) ?: return@forEach
            if (ArchiveBinaryPaths.isBinaryRelPath(relPath)) return@forEach
            val failure = runCatching {
                val content = bytes.decodeToString(throwOnInvalidSequence = true)
                RoomArchiveFamilies.checkRows(relPath, content)
            }.exceptionOrNull() ?: return@forEach
            return AppStrings.current.archiveEntryUnreadable(path, failure.message ?: failure::class.simpleName.orEmpty())
        }
        return null
    }
}

/** 一次导入的结论。 */
sealed interface ArchiveImportOutcome {

    /** 真的导了：写了什么见 [result]。 */
    data class Imported(val archive: File, val identity: String, val result: ImportResult.Ok) : ArchiveImportOutcome

    /** 这份档案已经导过 ⇒ 什么都不做（导入幂等）。 */
    data class AlreadyImported(val archive: File, val identity: String) : ArchiveImportOutcome

    /** 明确失败（共享层已撤回这次写下的内容；撤不回时原因里会说）。 */
    data class Failed(val reason: String) : ArchiveImportOutcome
}

/** [AppArchiveImport.plan] 的结论（第一步：端内零改动）。 */
sealed interface AppArchivePlanOutcome {

    /** 差异算好了：[plan] 给用户看，[AppArchiveImport.apply] 才真落地。 */
    data class Planned(
        val archive: File,
        val identity: String,
        val plan: ArchiveImportPlan,
        /** 算差异时用的那一份写入缝（落地也用它，不回炉重取）。 */
        val target: ArchiveImportTarget,
        /** 落地成功后记进去的已导入清单。 */
        val ledger: File,
    ) : AppArchivePlanOutcome

    /** 这份档案已经导过 ⇒ 不必再问用户。 */
    data class AlreadyImported(val archive: File, val identity: String) : AppArchivePlanOutcome

    /** 档案本身不成立 / 行数组预检不过；端内零改动。 */
    data class Failed(val reason: String) : AppArchivePlanOutcome
}
