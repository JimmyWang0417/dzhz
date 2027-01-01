package com.xjtu.toolbox.ios

import com.xjtu.toolbox.archive.AppearanceImport
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveInspection
import com.xjtu.toolbox.archive.ArchiveNames
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.CourseArchiveImport
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.PortablePreferences
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.archiveSourceOfBytes
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.HomeLayoutRevision
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.skin.AppSkins
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSURL
import platform.Foundation.dataWithContentsOfURL
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UniformTypeIdentifiers.UTTypeZIP
import platform.darwin.NSObject
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 数据存档在 iOS 上的读写。格式与其他端共用，见 docs/archive-format.md。 */
internal object IosArchive {
    /** 写进存档的来源；同一个值也给 WebDAV 上的快照用。 */
    const val CREATED_BY = "ios"
    val appVersion: String get() = "v$IOS_VERSION (iOS)"

    fun export(): ByteArray {
        val accounts = IosArchiveSnapshot.accounts()
        return IosZip.encode(
            StoreArchive.exportBinary(
                accounts = accounts,
                createdBy = CREATED_BY,
                appVersion = appVersion,
                stores = IosArchiveSnapshot.stores(accounts),
                files = IosArchiveSnapshot.files(accounts),
            ),
        )
    }

    /** 读一份存档，本机什么都不动。读不出来抛异常，消息可以直接给用户看。 */
    fun open(zip: ByteArray, workspace: IosWorkspace?): IosArchiveImport = open(IosZip.decode(zip), workspace)

    /** 云端备份的预览：只留这台手机上有的账号的、认得出来的。 */
    fun forPreview(entries: Map<String, ByteArray>): Map<String, ByteArray> {
        val suffixes = IosArchiveSnapshot.suffixes(IosArchiveSnapshot.accounts())
        return entries.filter { (path, content) -> usedHere(path, content, suffixes) }
    }

    private fun usedHere(path: String, content: ByteArray, suffixes: List<String>): Boolean {
        if (path == "manifest.json") return true
        ArchivePaths.parseStorePath(path)?.let { (base, suffix) ->
            return (suffix.isEmpty() || suffix in suffixes) && IosArchiveRules.acceptsStore(base) &&
                IosArchiveRules.isNamed(content, base, suffix)
        }
        val (relPath, suffix) = ArchivePaths.parseFilePath(path) ?: return false
        if (ArchiveBinaryPaths.isBinaryRelPath(relPath)) return true
        if (suffix.isNotEmpty() && suffix !in suffixes) return false
        if (ArchiveScoreReport.isFamily(relPath) && relPath != ArchiveScoreReport.CANONICAL_REL) return false
        return IosArchiveRules.acceptsFile(suffix, relPath)
    }

    private fun open(entries: Map<String, ByteArray>, workspace: IosWorkspace?): IosArchiveImport {
        val manifest = when (val checked = StoreArchive.inspect(archiveSourceOfBytes(entries))) {
            is ArchiveInspection.Failed -> throw IllegalArgumentException(IosStrings.current.archiveUnrecognized(checked.reason))
            is ArchiveInspection.Ok -> checked.manifest
        }
        // 没登录时也能先恢复：存档里只有一个账号，书架就记到它名下
        val owner = workspace?.accountId ?: manifest.accounts.singleOrNull()?.accountId
        val local = iosAccounts.current().accounts.map { ArchiveNames.suffixFor(it.accountId) }
        // 后缀从账号算，不用存档里写的那个
        val suffixes = (manifest.accounts.map { ArchiveNames.suffixFor(it.accountId) } + local + IOS_ANONYMOUS_SUFFIXES).distinct()
        val target = IosArchiveTarget(
            accountId = owner,
            suffixes = suffixes,
            isCurrent = { workspace?.isCurrent() ?: (iosAccounts.current().active == null) },
            currentAccount = { owner },
        )
        return IosArchiveImport(entries.filter { (path, content) -> accepts(path, content, owner, suffixes) }, target)
    }

    /** 只取外观、触感、阅读和场馆收藏这几项，且只补本机没设过的。完整的存档也能拿来读。 */
    fun openPreferences(zip: ByteArray, workspace: IosWorkspace?): IosPreferenceImport {
        val entries = IosZip.decode(zip)
        val appearance = AppearanceImport.preview(
            entries = entries.texts(AppearanceImport.paths),
            store = iosSnapshotStore(SettingsStore.APP_SETTINGS_FILE),
            accountType = workspace?.accountType,
            rules = IOS_BAR_RULES,
        )
        val others = open(entries.filterKeys { it in PortablePreferences.paths }, workspace)
        val plan = when (val planned = others.plan(ArchiveImportMode.MERGE)) {
            is ArchivePlanOutcome.Failed -> throw IllegalArgumentException(IosStrings.current.archiveUnrecognized(planned.reason))
            is ArchivePlanOutcome.Ok -> planned.plan
        }
        return IosPreferenceImport(appearance, others, plan) { workspace == null || workspace.isCurrent() }
    }

    fun exportPreferences(): ByteArray? = PortablePreferences.export(
        platform = CREATED_BY,
        version = appVersion,
        appearance = iosSnapshotStore(SettingsStore.APP_SETTINGS_FILE),
        store = ::iosSnapshotStore,
    )

    fun courseEntries(zip: ByteArray): Map<String, String> = IosZip.decode(zip).texts(CourseArchiveImport.paths)

    private fun Map<String, ByteArray>.texts(paths: Set<String>): Map<String, String> =
        filterKeys { it in paths }.mapValues { it.value.decodeToString() }

    private fun accepts(path: String, content: ByteArray, owner: String?, suffixes: List<String>): Boolean {
        ArchivePaths.parseStorePath(path)?.let { (base, suffix) ->
            return (suffix.isEmpty() || suffix in suffixes) && IosArchiveRules.acceptsStore(base) &&
                IosArchiveRules.isNamed(content, base, suffix)
        }
        val (relPath, suffix) = ArchivePaths.parseFilePath(path) ?: return true
        val family = ArchiveRowFamilies.of(relPath)?.takeIf { suffix.isEmpty() }
        return when (family) {
            // 其余用不上的文件留着，预览里会说明跳过了几条
            null, ArchiveRowFamilies.Family.CUSTOM_COURSES -> true
            ArchiveRowFamilies.Family.JIAOCAI_SHELF -> owner != null
            ArchiveRowFamilies.Family.DOWNLOAD_TASKS -> false
        }
    }
}

/** 读进来、还没写到本机的一份存档。 */
internal class IosArchiveImport(private val entries: Map<String, ByteArray>, private val target: IosArchiveTarget) {
    fun plan(mode: ArchiveImportMode): ArchivePlanOutcome =
        StoreArchive.plan(archiveSourceOfBytes(entries), target, mode, allowCredentials = false)

    fun apply(plan: ArchiveImportPlan): ImportResult {
        // 替换只针对这台手机。留着基线的话，下次同步会把备份里没有的从云端和其他设备上也删掉
        if (plan.mode == ArchiveImportMode.MIRROR) IosSync.forgetBaseline()
        return StoreArchive.apply(plan, target)
    }
}

/** 单独导入的外观与偏好。 */
internal class IosPreferenceImport(
    private val appearance: AppearanceImport,
    private val others: IosArchiveImport,
    private val plan: ArchiveImportPlan,
    private val isCurrent: () -> Boolean,
) {
    val count: Int = appearance.count + plan.diff.keysWritten
    val summary: String = buildList {
        addAll(appearance.labels)
        if (plan.diff.keysWritten > 0) add(IosStrings.current.archivePrefsSummary(plan.diff.keysWritten))
    }.joinToString("\n")

    /** 在主线程执行，免得和用户正在改的设置撞上。 */
    fun apply() {
        if (appearance.count > 0) appearance.applyTo(iosSnapshotStore(SettingsStore.APP_SETTINGS_FILE), isCurrent)
        val result = others.apply(plan)
        check(result is ImportResult.Ok) { IosStrings.current.archiveImportIncomplete }
    }
}

private fun iosSnapshotStore(name: String): ProcessSnapshotStore = IosSnapshotStore(keyValueStore(name))

/** iOS 只有一个进程，公共层要的「重新读一遍再改」这里直接执行。 */
private class IosSnapshotStore(store: KeyValueStore) : ProcessSnapshotStore, KeyValueStore by store {
    override fun <T> withFreshSnapshot(block: () -> T): T = block()
}

/** 本机数据被存档或同步改过之后，让已经打开的页面重读。只能在主线程调。 */
internal fun refreshAfterIosArchive(refreshAppearance: () -> Unit) {
    val skin = iosSettings.skinId
    if (skin != AppSkins.current?.id.orEmpty()) {
        // 选主题会顺手改头图开关，这里只是把界面换到已经写好的设置上
        val hero = iosSettings.skinHero
        AppSkins.select(AppSkins.find(skin))
        iosSettings.skinHero = hero
    }
    PrivateThings.reload()
    HomeLayoutRevision.bump()
    IosSignals.scheduleChanged()
    refreshAppearance()
}

/** UIKit 只弱引用 delegate，选择器开着的时候要自己留住它。 */
private var zipPickerDelegate: NSObject? = null

private class ZipPickerDelegate(private val onResult: (NSURL?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        finish(didPickDocumentsAtURLs.firstOrNull() as? NSURL)

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = finish(null)

    private fun finish(url: NSURL?) {
        zipPickerDelegate = null
        onResult(url)
    }
}

/** 在「文件」里选一个 zip 读进来；取消是 null，太大或读不出来抛异常。 */
internal suspend fun pickIosZip(): ByteArray? {
    val url = withContext(Dispatchers.Main) { pickZipUrl() } ?: return null
    return withContext(Dispatchers.IO) {
        val path = requireNotNull(url.path) { IosStrings.current.commonFileReadFailed }
        val files = NSFileManager.defaultManager
        try {
            // 从字典里取出来的数字，有的转成了 Kotlin 的，有的没有
            val size = when (val raw = files.attributesOfItemAtPath(path, null)?.get(NSFileSize)) {
                is Number -> raw.toLong()
                is NSNumber -> raw.longLongValue
                else -> 0L
            }
            require(size <= IosZip.MAX_TOTAL_BYTES) { IosStrings.current.archiveFileTooLarge }
            requireNotNull(NSData.dataWithContentsOfURL(url)) { IosStrings.current.commonFileReadFailed }.toByteArray()
        } finally {
            // 系统拷进来的副本，读完就用不上了
            files.removeItemAtPath(path, null)
        }
    }
}

private suspend fun pickZipUrl(): NSURL? = suspendCancellableCoroutine { waiting ->
    val delegate = ZipPickerDelegate { if (waiting.isActive) waiting.resume(it) }
    zipPickerDelegate = delegate
    val picker = UIDocumentPickerViewController(forOpeningContentTypes = listOf(UTTypeZIP), asCopy = true)
    picker.delegate = delegate
    if (!presentIos(picker)) {
        zipPickerDelegate = null
        waiting.resume(null)
    }
}
