@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.campus.iosWebVpn
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.home.HomeQuickRoutes
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.schedule.CustomCourseDraft
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootPath
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.plugin.ArtifactSelectionResult
import com.xjtu.toolbox.plugin.DefaultPluginFeedbackDelegate
import com.xjtu.toolbox.plugin.DistributionChannel
import com.xjtu.toolbox.plugin.DocumentPluginHost
import com.xjtu.toolbox.plugin.InspectedPackage
import com.xjtu.toolbox.plugin.KtorPluginCatalog
import com.xjtu.toolbox.plugin.MAX_JS_BUNDLE_BYTES
import com.xjtu.toolbox.plugin.MAX_PACKAGE_BYTES
import com.xjtu.toolbox.plugin.MAX_PACKAGE_ENTRIES
import com.xjtu.toolbox.plugin.MarketArtifactSelector
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.MarketIndex
import com.xjtu.toolbox.plugin.MobilePluginDetailScreen
import com.xjtu.toolbox.plugin.MobilePluginToolsScreen
import com.xjtu.toolbox.plugin.MobilePluginsPage
import com.xjtu.toolbox.plugin.PLUGIN_ID_PATTERN
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginBlobCache
import com.xjtu.toolbox.plugin.PluginCapabilityCall
import com.xjtu.toolbox.plugin.PluginCapabilityGrant
import com.xjtu.toolbox.plugin.PluginCapabilityMatrix
import com.xjtu.toolbox.plugin.PluginCatalog
import com.xjtu.toolbox.plugin.PluginCatalogSettings
import com.xjtu.toolbox.plugin.PluginCryptoOps
import com.xjtu.toolbox.plugin.PluginEntryReader
import com.xjtu.toolbox.plugin.PluginFeedbackDelegate
import com.xjtu.toolbox.plugin.PluginFiles
import com.xjtu.toolbox.plugin.PluginHostEnvironment
import com.xjtu.toolbox.plugin.PluginHttpCapability
import com.xjtu.toolbox.plugin.PluginHttpRequest
import com.xjtu.toolbox.plugin.PluginHttpResponse
import com.xjtu.toolbox.plugin.PluginInstallReview
import com.xjtu.toolbox.plugin.PluginJsChannelPolicy
import com.xjtu.toolbox.plugin.PluginJsHostBridge
import com.xjtu.toolbox.plugin.PluginJsPageScreen
import com.xjtu.toolbox.plugin.PluginJsRuntime
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.missingRequiredConsent
import com.xjtu.toolbox.plugin.PluginPlatform
import com.xjtu.toolbox.plugin.PluginPlatformDelegates
import com.xjtu.toolbox.plugin.PluginQuietRequests
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginRepoUrlParser
import com.xjtu.toolbox.plugin.PluginScreenUxDelegate
import com.xjtu.toolbox.plugin.PluginScreenUxLeases
import com.xjtu.toolbox.plugin.PluginSharedCapabilityHost
import com.xjtu.toolbox.plugin.PluginSubscriptionStore
import com.xjtu.toolbox.plugin.PluginWebStatusPage
import com.xjtu.toolbox.plugin.SUPPORTED_JS_RUNTIME
import com.xjtu.toolbox.plugin.ScreenUxState
import com.xjtu.toolbox.plugin.foldIcsLine
import com.xjtu.toolbox.plugin.inspectPluginPackage
import com.xjtu.toolbox.plugin.isSafePluginPath
import com.xjtu.toolbox.plugin.kmpPluginUserProfileError
import com.xjtu.toolbox.plugin.kmpPluginUserProfileJson
import com.xjtu.toolbox.plugin.requireCurrent
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.plugin.webVpnEnabled
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.plugin.IosJscPluginJsEngine
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.Foundation.NSCocoaErrorDomain
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileNoSuchFileError
import platform.Foundation.NSFileReadNoSuchFileError
import platform.Foundation.NSFileSize
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeRegular
import platform.Foundation.NSNumber
import platform.Foundation.NSRecursiveLock
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.PDFKit.PDFDocument
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType
import platform.UIKit.UIPasteboard
import platform.UIKit.UIScreen
import platform.UserNotifications.UNUserNotificationCenter
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import kotlin.concurrent.Volatile
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

private const val IOS_WEBVPN_GATEWAY_ORIGIN = "https://webvpn.xjtu.edu.cn"
private const val IOS_PLUGIN_NOTICE_PREFIX = "plugin:"
private const val IOS_PLUGIN_CATALOG_STORE = "plugin_catalog_cache"
private val IOS_UNIMPLEMENTED_CAPABILITIES: Set<String> = setOf(
    "cap.cas_site",
    "cap.file_pick",
    "cap.dialog_sheet",
    "cap.wifi_info",
    "cap.reader_extension",
    "cap.reader_page_grant",
    "cap.qr_scan_pick",
    "cap.offline_ocr",
    "cap.offline_speech",
    "cap.agent_tool",
    "cap.judge_read",
    "cap.campus_activity",
    "cap.dzpz_read",
    "cap.iclassface_read",
    "cap.ebook_shelf",
    "cap.community_read",
    "cap.bulletin_read",
    "cap.inbox_read",
)
private const val IOS_PLUGIN_CONSENT_STORE = "plugin_consent"
private const val IOS_PLUGIN_SUBSCRIPTIONS_STORE = "plugin_subscriptions"
private const val IOS_PLUGIN_AGENT_HANDOFFS_STORE = "plugin_agent_handoffs"
private const val IOS_PLUGIN_HOME_PINS_STORE = "plugin_home_pins"
private const val IOS_PLUGIN_SCHEDULE_DRAFTS_STORE = "plugin_schedule_drafts"
private const val MAX_PDF_TEXT_CHARS = 64_000
private const val MAX_IMAGE_DIMENSION = 4_096
private const val MAX_IMAGE_SOURCE_PIXELS = MAX_IMAGE_DIMENSION.toLong() * MAX_IMAGE_DIMENSION
private const val MAX_HANDOFF_PROMPT_CHARS = 4_000
private const val MAX_HANDOFF_CONTEXT_CHARS = 16_000
private const val MAX_SCHEDULE_DRAFT_BYTES = 16_384
private const val MAX_DRAFT_TITLE_CHARS = 120
private const val MAX_HOME_PINS_PER_PLUGIN = 16
private const val MAX_SUBSCRIPTION_REDIRECTS = 5
private val iosEffectiveHostVersion: Int get() = IOS_BUILD.coerceAtLeast(120)

@Serializable
private data class PersistedPluginConsent(
    val versionCode: Int,
    val granted: List<String> = emptyList(),
    val denied: List<String> = emptyList(),
    val updateSource: String = "",
)

private val hostCacheLock = NSRecursiveLock()
private var cachedWorkspace: IosWorkspace? = null
private var cachedHost: IosPluginHost? = null

internal object IosPluginSignals {
    private val _agentHandoffRevision = MutableStateFlow(0)
    val agentHandoffRevision = _agentHandoffRevision.asStateFlow()

    private val _homePinsRevision = MutableStateFlow(0)
    val homePinsRevision = _homePinsRevision.asStateFlow()

    private val _scheduleDraftRevision = MutableStateFlow(0)
    val scheduleDraftRevision = _scheduleDraftRevision.asStateFlow()

    fun bumpAgentHandoff() { _agentHandoffRevision.update { it + 1 } }
    fun bumpHomePins() { _homePinsRevision.update { it + 1 } }
    fun bumpScheduleDraft() { _scheduleDraftRevision.update { it + 1 } }
}

@Composable
private fun rememberIosPluginHost(context: IosPageContext): IosPluginHost {
    val host = remember(context.workspace) { obtainIosPluginHost(context) }
    val dark = LocalIsDarkTheme.current
    val primary = DzhzTheme.colors.accent.toArgb()
    SideEffect {
        host.attachNavigator(context.open)
        host.updateTheme(dark, primary)
    }
    return host
}

internal fun ensureIosPluginHost(workspace: IosWorkspace): IosPluginHost {
    hostCacheLock.lock()
    try {
        val current = cachedHost
        if (cachedWorkspace === workspace && current != null) {
            return current
        }
        current?.dispose()
        val created = IosPluginHost(workspace) {}
        cachedWorkspace = workspace
        cachedHost = created
        created.primeRecordsAsync()
        return created
    } finally {
        hostCacheLock.unlock()
    }
}

private fun obtainIosPluginHost(context: IosPageContext): IosPluginHost {
    hostCacheLock.lock()
    try {
        val current = cachedHost
        if (cachedWorkspace === context.workspace && current != null) {
            current.attachNavigator(context.open)
            return current
        }
        current?.dispose()
        val created = IosPluginHost(context.workspace, context.open)
        cachedWorkspace = context.workspace
        cachedHost = created
        return created
    } finally {
        hostCacheLock.unlock()
    }
}

private fun runOnMain(block: () -> Unit) {
    if (NSThread.isMainThread) block() else dispatch_async(dispatch_get_main_queue(), block)
}

/** A lease may be released inline on main before an earlier background update reaches the queue. */
internal class IosPluginScreenUpdates(
    postToMain: (() -> Unit) -> Unit,
    private val applyState: (ScreenUxState) -> Unit,
) {
    val leases: PluginScreenUxLeases = PluginScreenUxLeases { postToMain(::applyLatest) }

    private fun applyLatest() {
        applyState(leases.currentState())
    }
}

private fun triggerIosHaptic(style: String): Boolean {
    runOnMain {
        when (style.trim().lowercase()) {
            "heavy", "strong" ->
                UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleHeavy).impactOccurred()
            "medium" ->
                UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium).impactOccurred()
            "success" ->
                UINotificationFeedbackGenerator().notificationOccurred(UINotificationFeedbackType.UINotificationFeedbackTypeSuccess)
            "warning" ->
                UINotificationFeedbackGenerator().notificationOccurred(UINotificationFeedbackType.UINotificationFeedbackTypeWarning)
            "error" ->
                UINotificationFeedbackGenerator().notificationOccurred(UINotificationFeedbackType.UINotificationFeedbackTypeError)
            else ->
                UIImpactFeedbackGenerator(style = UIImpactFeedbackStyle.UIImpactFeedbackStyleLight).impactOccurred()
        }
    }
    return true
}

/**
 * Bounded raw-DEFLATE + CRC32 codec backed by Apple's system `zlib`.
 */
internal val iosZipCodec: BoundedZip.Codec = object : BoundedZip.Codec {
    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        if (length <= 0) return
        memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            stream.next_in = null
            stream.avail_in = 0u
            check(inflateInit2_(stream.ptr, -15, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK) {
                IosStrings.current.zipDecompressFailed
            }
            val chunkSize = 8192
            val outBuf = ByteArray(chunkSize)
            try {
                input.usePinned { inPin ->
                    outBuf.usePinned { outPin ->
                        stream.next_in = inPin.addressOf(offset).reinterpret<UByteVar>()
                        stream.avail_in = length.toUInt()
                        while (true) {
                            stream.next_out = outPin.addressOf(0).reinterpret<UByteVar>()
                            stream.avail_out = chunkSize.toUInt()
                            val rc = inflate(stream.ptr, Z_NO_FLUSH)
                            val produced = chunkSize - stream.avail_out.toInt()
                            if (produced > 0) emit(outBuf, produced)
                            if (rc == Z_STREAM_END) break
                            if (rc != Z_OK && rc != Z_BUF_ERROR) {
                                throw IllegalArgumentException(IosStrings.current.agentZipCorrupted)
                            }
                            if (rc == Z_BUF_ERROR && produced == 0) {
                                throw IllegalArgumentException(IosStrings.current.agentZipCorrupted)
                            }
                        }
                    }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
    }

    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt =
        if (count <= 0) previous
        else chunk.usePinned {
            crc32(previous.toULong(), it.addressOf(0).reinterpret<UByteVar>(), count.toUInt())
        }.toUInt()
}

private fun inspectIosPluginArchive(bytes: ByteArray): InspectedPackage {
    val zip = BoundedZip(bytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, iosZipCodec)
    return inspectPluginPackage(
        names = zip.names,
        supportedApi = 0,
        reader = PluginEntryReader { name, consume -> zip.read(name, consume) },
    )
}

private fun readZipEntryBytes(archiveBytes: ByteArray, path: String, limit: Long): ByteArray? {
    if (!isSafePluginPath(path)) return null
    val zip = BoundedZip(archiveBytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, iosZipCodec)
    if (path !in zip.names) return null
    val out = Buffer()
    zip.read(path) { chunk, count ->
        if (count !in 1..chunk.size || out.size + count > limit) {
            throw IllegalArgumentException(IosStrings.current.pluginsFileTooLarge)
        }
        out.write(chunk, 0, count)
    }
    return out.readByteArray()
}

// UIKit may defer decoding until drawInRect. Limit the source, even for tiny thumbnails.
internal fun canResizeIosPluginImage(width: Int, height: Int): Boolean =
    width > 0 && height > 0 && width.toLong() * height <= MAX_IMAGE_SOURCE_PIXELS

internal fun iosPluginHostEnvironment(hostVersionCode: Int) = PluginHostEnvironment(
    platform = "ios",
    supportedRuntimes = setOf(SUPPORTED_JS_RUNTIME, "web", "web-ui", "declarative"),
    hostVersionCode = hostVersionCode,
    supportedCapabilities = PluginCapabilityMatrix.supportedIdsFor(PluginPlatform.IOS, hostVersionCode) -
        IOS_UNIMPLEMENTED_CAPABILITIES,
    // Only JavaScriptCore installs the host capability bridge.
    capabilityRuntimes = setOf(SUPPORTED_JS_RUNTIME),
)

internal fun PluginHostEnvironment.iosUnsupportedManifestReason(manifest: PluginManifest): String? {
    val runtime = if (manifest.isJs) manifest.jsRuntime else manifest.type
    if (runtime !in supportedRuntimes || manifest.isJs != (runtime == SUPPORTED_JS_RUNTIME)) {
        return IosStrings.current.pluginsUnsupportedType(runtime.ifBlank { manifest.type })
    }
    val missing = missingCapabilities(runtime, manifest.requiredCapabilities)
    if (missing.isEmpty()) return null
    return NetworkStrings.current.artifactSelectMissingCapability(missing.joinToString(", "))
}

/** A previous host may have granted optional capabilities that this runtime cannot invoke. */
internal fun PluginHostEnvironment.iosGrants(manifest: PluginManifest, granted: List<String>): List<String> {
    if (!manifest.isJs || manifest.jsRuntime != SUPPORTED_JS_RUNTIME) return emptyList()
    return granted.distinct() - missingCapabilities(manifest.jsRuntime, granted).toSet()
}

internal fun PluginManifest.requireIosConsent(granted: List<String>, denied: List<String>) {
    val missing = missingRequiredConsent(granted, denied)
    require(missing.isEmpty()) { "${CoreStrings.current.pluginCapDenied} ${missing.joinToString(", ")}" }
}

internal fun PluginHostEnvironment.applyIosConsent(record: PluginRecord, raw: String?): PluginRecord {
    val consent = raw?.let {
        runCatching { AppJson.decodeFromString(PersistedPluginConsent.serializer(), it) }.getOrNull()
    }?.takeIf { it.versionCode == record.versionCode }
    val granted = iosGrants(record.manifest, consent?.granted ?: record.grantedCapabilities)
    val denied = consent?.denied ?: record.deniedCapabilities
    return record.copy(
        enabled = record.enabled && record.manifest.missingRequiredConsent(granted, denied).isEmpty(),
        grantedCapabilities = granted,
        deniedCapabilities = denied,
        updateSource = consent?.updateSource ?: record.updateSource,
    )
}

internal val PluginManifest.iosConsentKey: String get() = "$id:$versionCode"

/** The registry selects the active version. Stage its consent without overwriting the old version. */
internal suspend fun PluginInstallReview.commitWithIosConsent(
    installed: List<PluginRecord>,
    granted: List<String>,
    denied: List<String>,
    updateSource: String,
    writeDurably: (String, String?) -> Unit,
    commitArchive: suspend () -> Unit,
) {
    // A repeated review must never replace the consent of an already committed version.
    requireCurrent(installed)
    check(previousRecord?.versionCode != manifest.versionCode)
    manifest.requireIosConsent(granted, denied)
    val consent = PersistedPluginConsent(manifest.versionCode, granted, denied.distinct(), updateSource)
    val key = manifest.iosConsentKey
    writeDurably(key, AppJson.encodeToString(PersistedPluginConsent.serializer(), consent))
    try {
        commitArchive()
    } catch (failure: Throwable) {
        // A leftover staged value is unreachable unless a retry first replaces it with fresh consent.
        runCatching { writeDurably(key, null) }
        throw failure
    }
}

internal class IosPluginFiles(private val directory: () -> String = { "${keyValueStoreRootPath()}/plugins" }) : PluginFiles {
    private val fm = NSFileManager.defaultManager
    private val root: String by lazy {
        val dir = directory()
        val created = fm.createDirectoryAtPath(
            dir,
            withIntermediateDirectories = true,
            attributes = null,
            error = null,
        )
        check(created || fm.fileExistsAtPath(dir)) { IosStrings.current.pluginsDirUnavailable }
        dir
    }

    private fun pathOf(key: String): String {
        require(key.isNotBlank() && '/' !in key && '\\' !in key && ".." !in key && '\u0000' !in key) {
            IosStrings.current.pluginsPackageReadFailed
        }
        return "$root/$key"
    }

    private fun fileSize(path: String): Long? = memScoped {
        // fileExistsAtPath also returns false for access errors. Only a definite absence is safe.
        val failure = alloc<ObjCObjectVar<NSError?>>()
        failure.value = null
        val attributes = fm.attributesOfItemAtPath(path, failure.ptr)
        if (attributes == null) {
            val reason = failure.value
            if (reason != null && reason.domain == NSCocoaErrorDomain &&
                (reason.code == NSFileReadNoSuchFileError || reason.code == NSFileNoSuchFileError)
            ) return@memScoped null
            error(IosStrings.current.pluginsPackageReadFailed)
        }
        check(attributes[NSFileType] == NSFileTypeRegular) { IosStrings.current.pluginsPackageReadFailed }
        when (val raw = attributes[NSFileSize]) {
            is Number -> raw.toLong()
            is NSNumber -> raw.longLongValue
            else -> error(IosStrings.current.pluginsPackageReadFailed)
        }
    }

    fun sizeOf(key: String): Long? = runCatching { fileSize(pathOf(key)) }.getOrNull()

    override fun read(key: String, limit: Int): ByteArray? {
        val path = pathOf(key)
        val size = fileSize(path) ?: return null
        require(size in 0L..limit.toLong()) { IosStrings.current.pluginsFileTooLarge }
        val data = checkNotNull(NSData.dataWithContentsOfFile(path)) { IosStrings.current.pluginsPackageReadFailed }
        require(data.length <= limit.toULong()) { IosStrings.current.pluginsFileTooLarge }
        return data.toByteArray()
    }

    override fun replace(key: String, bytes: ByteArray) {
        val path = pathOf(key)
        val ok = bytes.toNSData().writeToFile(path, atomically = true)
        check(ok) { IosStrings.current.commonFileWriteFailed }
    }

    override fun remove(key: String) {
        val path = pathOf(key)
        if (fm.fileExistsAtPath(path)) {
            fm.removeItemAtPath(path, null)
        }
    }

    override fun names(): List<String> =
        fm.contentsOfDirectoryAtPath(root, null)?.filterIsInstance<String>().orEmpty()
}

/** An enabled installation can start loads. Retiring it permanently invalidates its old load tokens. */
internal class IosPluginLifecycle {
    private val lock = Any()
    private val epochs = mutableMapOf<String, Long>()
    private val disabled = mutableSetOf<String>()
    private var disposed = false

    /** A workspace change permanently closes registration, even for loads still reading an archive. */
    fun dispose() = synchronizedBlock(lock) {
        disposed = true
    }

    fun invalidate(id: String) = synchronizedBlock(lock) {
        disabled += id
        epochs[id] = (epochs[id] ?: 0L) + 1L
    }

    fun enable(id: String) = synchronizedBlock(lock) {
        disabled -= id
    }

    private fun activeEpochLocked(id: String): Long? =
        if (disposed || id in disabled) null else epochs[id] ?: 0L

    fun activeEpoch(id: String): Long? = synchronizedBlock(lock) { activeEpochLocked(id) }

    fun registerIfCurrent(id: String, epoch: Long, register: () -> Unit): Boolean = synchronizedBlock(lock) {
        if (activeEpochLocked(id) != epoch) return@synchronizedBlock false
        register()
        true
    }
}

/** Serialized by the host lifecycle mutex. A marker never authorizes deleting an installed plugin. */
internal class IosPluginUninstalls(
    private val archive: PluginArchiveStore,
    private val lifecycle: IosPluginLifecycle,
    private val keys: () -> Set<String>,
    private val writeDurably: (String, String?) -> Unit,
    private val cleanup: (String) -> Unit,
) {
    // Neither a plugin ID nor a versioned consent key can begin with a colon.
    private val prefix = ":uninstall:"

    suspend fun uninstall(id: String, refreshHost: suspend () -> Unit) {
        require(PLUGIN_ID_PATTERN.matches(id))
        archive.refresh()
        val installed = archive.records.value.firstOrNull { it.id == id }
        if (installed != null) {
            // Journal first. An interrupted registry write leaves the installed record authoritative.
            writeDurably(prefix + id, installed.versionCode.toString())
            archive.update(id) { null }
        } else if (prefix + id !in keys()) return
        val failure = runCatching { finish(id) }.exceptionOrNull()
        try {
            refreshHost()
        } catch (error: Throwable) {
            if (failure == null) throw error
            failure.addSuppressed(error)
        }
        failure?.let { throw it }
    }

    suspend fun refreshAndRetry(id: String? = null) {
        // A new host starts with an empty snapshot even if the registry cannot be read.
        archive.refresh()
        val pending = keys().filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }
            .filter { (id == null || id == it) && PLUGIN_ID_PATTERN.matches(it) }
        if (pending.isEmpty()) return
        val installed = archive.records.value.mapTo(mutableSetOf()) { it.id }
        val retries = pending.filterNot { it in installed }.map { key -> { finish(key) } }
        runIosCleanupSteps(*retries.toTypedArray())
    }

    private fun finish(id: String) {
        lifecycle.invalidate(id)
        cleanup(id)
        writeDurably(prefix + id, null)
    }
}

internal fun runIosCleanupSteps(vararg steps: () -> Unit) {
    var failure: Throwable? = null
    for (step in steps) {
        try {
            step()
        } catch (error: Throwable) {
            val first = failure
            if (first == null) failure = error else first.addSuppressed(error)
        }
    }
    failure?.let { throw it }
}

/**
 * Full iOS [DocumentPluginHost] backed by `Application Support/xjtu-dzhz/plugins`,
 * [KtorPluginCatalog], [PluginSubscriptionStore], [IosJscPluginJsEngine], and
 * [PluginSharedCapabilityHost].
 */
internal class IosPluginHost(
    private val workspace: IosWorkspace,
    initialOpen: (AppRoute) -> Unit,
) : DocumentPluginHost() {
    private val files = IosPluginFiles()
    private val catalogCacheStore = keyValueStore(IOS_PLUGIN_CATALOG_STORE)
    private val consentStore = keyValueStore(IOS_PLUGIN_CONSENT_STORE)
    private val homePinsStore = keyValueStore(IOS_PLUGIN_HOME_PINS_STORE)
    private val avatarCache = IosPluginAvatarCache()
    private val lifecycle = IosPluginLifecycle()
    private val handoffs = IosPluginAgentHandoffs(workspace.accountId, lifecycle, ::activeAccount)
    private val scheduleDrafts = IosPluginScheduleDrafts(workspace.accountId, lifecycle, ::activeAccount)
    private val lifecycleMutation = Mutex()

    private fun activeAccount(): String? = when {
        !workspace.scope.isActive -> null
        workspace.options.demo -> DEMO_ACCOUNT_ID
        else -> workspace.accounts.current().takeIf { it.committed }?.active?.accountId
    }

    @Volatile private var openRouteCallback: (AppRoute) -> Unit = initialOpen
    @Volatile private var isDarkThemeNow: Boolean = false
    @Volatile private var primaryColorNow: Int = 0

    // Isolated no-cookie HTTP client shared only with plugin HTTPS requests and repo subscriptions.
    private val pluginHttpClient: HttpClient by lazy {
        HttpClient(toolboxEngine()) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 30_000
            }
        }
    }

    private val catalog = KtorPluginCatalog(
        engine = toolboxEngine(),
        read = { catalogCacheStore.getString("index") },
        write = { catalogCacheStore.putString("index", it) },
        checkDestination = { checkedIosPluginUrl(it) },
    )

    override val hostEnvironment = iosPluginHostEnvironment(iosEffectiveHostVersion)

    val archiveStore = PluginArchiveStore(
        files = files,
        hostVersion = iosEffectiveHostVersion,
        inspect = ::inspectIosPluginArchive,
        unsupported = hostEnvironment::iosUnsupportedManifestReason,
    )

    override val hostVersion: Int = iosEffectiveHostVersion
    private val uninstalls = IosPluginUninstalls(
        archiveStore, lifecycle, consentStore::keys, consentStore::putStringDurably, ::cleanupUninstalledPlugin,
    )
    override val work: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        // Earlier builds stored unowned drafts. Never load them into an account's inbox.
        work.launch(Dispatchers.IO) {
            for (name in listOf(IOS_PLUGIN_AGENT_HANDOFFS_STORE, IOS_PLUGIN_SCHEDULE_DRAFTS_STORE)) {
                runCatching {
                    val legacy = keyValueStore(name, retainCorruptCopy = false)
                    if (legacy.keys().isNotEmpty()) legacy.clear()
                }
            }
        }
    }

    override var records: List<PluginRecord> by mutableStateOf(emptyList())
        private set

    override var brokenIds: Set<String> by mutableStateOf(emptySet())
        private set

    override val subscriptionStore: PluginSubscriptionStore = PluginSubscriptionStore(
        store = keyValueStore(IOS_PLUGIN_SUBSCRIPTIONS_STORE),
        fetchJson = ::fetchSubscriptionJson,
    )

    override val jsRuntime: PluginJsRuntime = PluginJsRuntime(
        engine = IosJscPluginJsEngine(),
        policy = PluginJsChannelPolicy(DistributionChannel.OPEN_SOURCE_SIDELOAD),
        hostVersionCode = iosEffectiveHostVersion,
        platform = "ios",
        isDarkTheme = isDarkThemeNow,
        primaryColor = primaryColorNow,
    )

    private var savedScreenBrightness: Double? = null

    val screenUxLeases = IosPluginScreenUpdates(::runOnMain, ::applyScreenState).leases

    private fun applyScreenState(state: ScreenUxState) {
        UIApplication.sharedApplication.idleTimerDisabled = state.keepScreenOn
        val requested = state.brightness
        if (requested != null) {
            if (savedScreenBrightness == null) {
                savedScreenBrightness = UIScreen.mainScreen.brightness
            }
            UIScreen.mainScreen.brightness = requested.toDouble().coerceIn(0.05, 1.0)
        } else {
            savedScreenBrightness?.let { previous ->
                UIScreen.mainScreen.brightness = previous
                savedScreenBrightness = null
            }
        }
    }

    private val screenUxDelegate = object : PluginScreenUxDelegate {
        override fun update(
            pluginId: String,
            sessionId: String,
            keepScreenOn: Boolean?,
            brightness: Float?,
            sensitiveContent: Boolean?,
        ): String {
            val effectiveSession = sessionId.ifBlank { "default" }
            val next = screenUxLeases.acquireOrUpdate(
                pluginId = pluginId,
                sessionId = effectiveSession,
                keepScreenOn = keepScreenOn,
                brightness = brightness,
                sensitiveContent = sensitiveContent,
            )
            return buildJsonObject {
                put("ok", true)
                put("keepScreenOn", next.keepScreenOn)
                next.brightness?.let { put("brightness", it) }
                put("sensitiveContent", next.sensitiveContent)
            }.toString()
        }

        override fun releaseSession(pluginId: String, sessionId: String) {
            screenUxLeases.releaseSession(pluginId, sessionId.ifBlank { "default" })
        }

        override fun releasePlugin(pluginId: String) {
            screenUxLeases.releasePlugin(pluginId)
        }
    }

    private val feedbackDelegate = object : PluginFeedbackDelegate {
        private val fallback = DefaultPluginFeedbackDelegate()
        override fun toast(message: String) = fallback.toast(message)
        override fun failure(message: String) = fallback.failure(message)
        override fun log(level: String, tag: String, message: String) = fallback.log(level, tag, message)
        override fun haptic(style: String): Boolean = triggerIosHaptic(style)
    }

    val capabilityHost: PluginSharedCapabilityHost by lazy {
        PluginSharedCapabilityHost(
            delegates = PluginPlatformDelegates(
                platform = PluginPlatform.IOS,
                hostVersion = iosEffectiveHostVersion,
                isDarkTheme = { isDarkThemeNow },
                primaryColor = { primaryColorNow },
                readPackageFile = ::readPackageFile,
                httpTransport = ::executePluginHttp,
                feedback = feedbackDelegate,
                screenUx = screenUxDelegate,
                fileExport = ::exportPluginFile,
                clipboardWrite = { text ->
                    runOnMain { UIPasteboard.generalPasteboard.string = text }
                    true
                },
                share = ::sharePluginContent,
                shareWithPlugin = ::sharePluginContentWithPlugin,
                supportedCapabilitiesOverride = hostEnvironment.supportedCapabilities,
                externalLink = { url ->
                    runOnMain { openInSafari(url) }
                    true
                },
                reminderSync = ::syncPluginReminder,
                focusQuietSet = { pluginId, untilMs ->
                    PluginQuietRequests.setFocusUntilMs(pluginId, untilMs)
                    true
                },
                schoolTool = ::executeSchoolTool,
                userProfile = ::readRedactedUserProfile,
                secureStoreFactory = { name -> secureKeyValueStore(name) },
                keyValueFactory = { name -> keyValueStore(name) },
                openRoute = { routeId ->
                    val route = appRouteOf(routeId) ?: return@PluginPlatformDelegates false
                    runOnMain { openRouteCallback(route) }
                    true
                },
                openPluginPage = { pluginId, page ->
                    runOnMain { openRouteCallback(AppRoute.Plugin(pluginId, page)) }
                    true
                },
                openCampusBrowser = { url ->
                    runOnMain { openRouteCallback(AppRoute.Browser(url, external = true)) }
                    true
                },
                haptic = ::triggerIosHaptic,
                networkStatus = {
                    val online = IosNetwork.online.value ?: true
                    buildJsonObject {
                        put("ok", true)
                        put("online", online)
                        put("transport", "unknown")
                    }.toString()
                },
                dialer = { phone ->
                    val target = if (phone.startsWith("tel:", ignoreCase = true)) phone else "tel:$phone"
                    runOnMain { openInSafari(target) }
                    true
                },
                calendarDraft = ::openCalendarDraft,
                selfTodo = ::handleSelfTodo,
                pdfRead = ::readPluginPdf,
                imageOps = ::handleImageOps,
                agentHandoff = ::handoffToAgent,
                homeShortcut = ::handleHomeShortcut,
                customScheduleDraft = ::handleCustomScheduleDraft,
                zipCodec = iosZipCodec,
            ),
        )
    }

    fun attachNavigator(open: (AppRoute) -> Unit) {
        openRouteCallback = open
    }

    fun updateTheme(dark: Boolean, primaryColor: Int) {
        isDarkThemeNow = dark
        primaryColorNow = primaryColor
    }

    override fun supportedCapabilityIds(): Set<String> = hostEnvironment.supportedCapabilities

    override fun supportsHomeEntry(manifest: PluginManifest): Boolean =
        hostEnvironment.iosUnsupportedManifestReason(manifest) == null

    override fun cached(url: String): MarketIndex? = catalog.catalog.cached(url)

    override suspend fun load(force: Boolean): PluginCatalog.Loaded =
        withContext(Dispatchers.IO) { catalog.catalog.load(PluginCatalogSettings.url, force) }

    override fun formatCount(value: Long): String =
        if (value >= 1_000L) "${formatFixed(value / 1_000.0, 1)}k" else value.toString()

    override fun formatDate(value: Long): String {
        val dt = campusDateTimeOf(value)
        return "${dt.year}-${formatTwoDigits(dt.month.ordinal + 1)}-${formatTwoDigits(dt.day)}"
    }

    override fun avatar(record: PluginRecord, path: String): ImageBitmap? {
        if (path.isBlank() || !isSafePluginPath(path)) return null
        val key = "${record.id}:${record.versionCode}:$path"
        return avatarCache.getOrLoad(key) { limit -> readZipEntryBytes(archiveStore.bytes(record), path, limit) }
    }

    override suspend fun installedSize(record: PluginRecord): Long? = withContext(Dispatchers.IO) {
        files.sizeOf("${record.id}-${record.versionCode}.zip")
    }

    override fun clearTemporaryPackages(): Int = 0

    override fun open(route: AppRoute) {
        openRouteCallback(route)
    }

    override suspend fun pickPackage(): ByteArray? = pickIosZip()

    override suspend fun inspectLocal(bytes: ByteArray): PluginInstallReview =
        withContext(Dispatchers.IO) {
            overlayReview(archiveStore.prepare(bytes))
        }

    override fun unsupportedReason(entry: MarketEntry): String? =
        when (val selection = MarketArtifactSelector.select(entry, hostEnvironment)) {
            is ArtifactSelectionResult.Selected -> null
            is ArtifactSelectionResult.Incompatible -> selection.message
        }

    override suspend fun inspectMarket(entry: MarketEntry): PluginInstallReview =
        inspectMarketForEnv(entry)

    override suspend fun inspectMarketForEnv(entry: MarketEntry): PluginInstallReview =
        inspectMarketForEnv(entry, usesPlaceholderId = false)

    override suspend fun inspectMarketForEnv(entry: MarketEntry, usesPlaceholderId: Boolean): PluginInstallReview =
        withContext(Dispatchers.IO) {
            val selected = when (val result = MarketArtifactSelector.select(entry, hostEnvironment)) {
                is ArtifactSelectionResult.Selected -> result
                is ArtifactSelectionResult.Incompatible -> throw IllegalArgumentException(result.message)
            }
            val artifact = selected.artifact
            val downloadEntry = entry.copy(
                download = artifact.download,
                mirrors = artifact.mirrors,
                sha256 = artifact.sha256,
                size = artifact.size,
                isWeb = artifact.runtime == "web",
                isWebUi = artifact.runtime == "web-ui",
                minAppVersionCode = artifact.minHostVersionCode,
                rawType = artifact.runtime,
            )
            val bytes = catalog.download(downloadEntry)
            val normalizedType = if (artifact.runtime == SUPPORTED_JS_RUNTIME) "js" else artifact.runtime
            val sourceEntry = downloadEntry.copy(rawType = normalizedType)
            overlayReview(archiveStore.prepare(bytes, source = sourceEntry, usesPlaceholderId = usesPlaceholderId))
        }

    override suspend fun commit(pending: PluginInstallReview) {
        commitWithCapabilities(pending, emptyList(), emptyList(), "")
    }

    // Keep archive mutations, runtime retirement and consent publication in the same order.
    private suspend fun mutateLifecycle(block: suspend () -> Unit) = withContext(Dispatchers.IO) {
        lifecycleMutation.withLock { block() }
    }

    override suspend fun commitWithCapabilities(
        pending: PluginInstallReview,
        granted: List<String>,
        denied: List<String>,
        updateSource: String,
    ) = mutateLifecycle {
        val overlaid = pending as? IosOverlaidReview
        val review = overlaid?.raw ?: pending as PluginArchiveStore.Review
        val previous = review.previousRecord
        val id = review.manifest.id
        if (previous == null) uninstalls.refreshAndRetry(id)
        val accepted = hostEnvironment.iosGrants(review.manifest, granted)
        review.commitWithIosConsent(
            archiveStore.records.value, accepted, denied, updateSource, consentStore::putStringDurably,
        ) { archiveStore.commit(review) }
        // A failed consent or archive write must leave the current generation intact.
        lifecycle.invalidate(id)
        if (previous != null) {
            jsRuntime.retirePlugin(previous.id, uninstall = false)
            capabilityHost.revokePlugin(previous.id, uninstall = false)
            runCatching { consentStore.remove(previous.manifest.iosConsentKey) }
            runCatching { consentStore.remove(id) } // Legacy unversioned entry.
        }
        if (review.startsEnabled) lifecycle.enable(id)
        avatarCache.invalidate(id)
        refresh()
    }

    override fun cancel(pending: PluginInstallReview) = Unit

    override suspend fun refresh() = withContext(Dispatchers.IO) {
        archiveStore.refresh()
        val overlaid = archiveStore.records.value.map(::applyPersistedConsent)
        withContext(Dispatchers.Main) {
            records = overlaid
        }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) = mutateLifecycle {
        if (enabled) {
            archiveStore.refresh()
            val record = applyPersistedConsent(archiveStore.records.value.single { it.id == id })
            record.manifest.requireIosConsent(record.grantedCapabilities, record.deniedCapabilities)
        }
        archiveStore.setEnabled(id, enabled)
        if (enabled) {
            lifecycle.enable(id)
        } else {
            lifecycle.invalidate(id)
            jsRuntime.retirePlugin(id, uninstall = false)
            capabilityHost.revokePlugin(id, uninstall = false)
        }
        refresh()
    }

    override val supportsToolToggles: Boolean get() = true

    override suspend fun setToolsEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        archiveStore.setToolsEnabled(id, enabled)
        refresh()
    }

    override suspend fun setToolEnabled(id: String, tool: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        archiveStore.setToolEnabled(id, tool, enabled)
        refresh()
    }

    override suspend fun setVpnEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        archiveStore.update(id) { it.copy(vpnOverride = enabled) }
        refresh()
    }

    override suspend fun uninstall(id: String) = mutateLifecycle {
        uninstalls.uninstall(id, ::refresh)
    }

    private fun cleanupUninstalledPlugin(id: String) = runIosCleanupSteps(
        { jsRuntime.retirePlugin(id, uninstall = true) },
        { capabilityHost.revokePlugin(id, uninstall = true) },
        {
            consentStore.keys().filter { it == id || it.startsWith("$id:") }
                .forEach { consentStore.putStringDurably(it, null) }
        },
        { handoffs.clear(id) },
        { homePinsStore.putStringDurably(id, null) },
        { scheduleDrafts.clear(id) },
        { subscriptionStore.bindPluginSource(id, com.xjtu.toolbox.plugin.PluginUpdateSource.Market) },
        { avatarCache.invalidate(id) },
    )

    fun primeRecordsAsync() {
        work.launch {
            runCatching { mutateLifecycle { uninstalls.refreshAndRetry() } }
            val overlaid = archiveStore.records.value.map(::applyPersistedConsent)
            withContext(Dispatchers.Main) {
                records = overlaid
            }
        }
    }

    /** Thread-safe consent-overlaid snapshot for non-UI callers such as [IosAgentHost]. */
    fun recordsSnapshot(): List<PluginRecord> =
        archiveStore.records.value.map(::applyPersistedConsent)

    suspend fun ensureJsLoaded(record: PluginRecord, forceReload: Boolean = false) = withContext(Dispatchers.IO) {
        validateJsLoadRequest(record)
        if (!forceReload && jsRuntime.activeGeneration(record.id) != null) return@withContext

        jsRuntime.ensurePluginLoaded(record.id, forceReload = forceReload) {
            val startEpoch = captureAuthorizedLoadEpoch(record)
            val (scriptSource, actualSha) = verifyAndReadJsSource(record)
            try {
                val generation = jsRuntime.loadPlugin(record, scriptSource, actualSha) { gen ->
                    buildAuthorizedJsBridge(record, gen, startEpoch)
                }
                if (!isLoadStillAuthorized(record.id, startEpoch)) {
                    jsRuntime.retirePlugin(record.id, uninstall = false)
                    capabilityHost.revokePlugin(record.id, uninstall = false)
                    throw IllegalStateException(IosStrings.current.pluginsDisabledHint)
                }
                withContext(Dispatchers.Main) { brokenIds = brokenIds - record.id }
                generation
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Throwable) {
                capabilityHost.revokePlugin(record.id, uninstall = false)
                if (isLoadStillAuthorized(record.id, startEpoch)) {
                    withContext(Dispatchers.Main) { brokenIds = brokenIds + record.id }
                }
                throw failure
            }
        }
    }

    private fun validateJsLoadRequest(record: PluginRecord) {
        record.manifest.requireIosConsent(record.grantedCapabilities, record.deniedCapabilities)
        if (!record.enabled || lifecycle.activeEpoch(record.id) == null) {
            throw IllegalStateException(IosStrings.current.pluginsDisabledHint)
        }
        if (!record.manifest.isJs || record.manifest.jsRuntime != SUPPORTED_JS_RUNTIME) {
            throw IllegalStateException(IosStrings.current.pluginsUnsupportedType(record.manifest.type))
        }
        if (!jsRuntime.isJsAllowed()) {
            throw IllegalStateException(IosStrings.current.pluginsJsDisabled)
        }
    }

    private fun captureAuthorizedLoadEpoch(record: PluginRecord): Long {
        val startEpoch = lifecycle.activeEpoch(record.id)
            ?: throw IllegalStateException(IosStrings.current.pluginsDisabledHint)
        val installed = archiveStore.records.value.firstOrNull { it.id == record.id }
        if (installed == null || !installed.enabled || applyPersistedConsent(installed) != record) {
            throw IllegalStateException(IosStrings.current.pluginsDisabledHint)
        }
        return startEpoch
    }

    private fun isLoadStillAuthorized(pluginId: String, startEpoch: Long): Boolean =
        lifecycle.activeEpoch(pluginId) == startEpoch

    private fun verifyAndReadJsSource(record: PluginRecord): Pair<String, String> {
        val verified = archiveStore.verifyInstalled(record)
        val entryPath = verified.runtime.jsEntry.ifBlank { "plugin.mjs" }
        val entryFile = verified.files[entryPath]
            ?: throw IllegalStateException(IosStrings.current.pluginsJsEntryMissing(entryPath))
        val archiveBytes = archiveStore.bytes(record)
        val scriptBytes = readZipEntryBytes(archiveBytes, entryPath, MAX_JS_BUNDLE_BYTES)
            ?: throw IllegalStateException(IosStrings.current.pluginsJsEntryMissing(entryPath))
        val actualSha = PluginCryptoOps.sha256(scriptBytes).toHex()
        if (actualSha != entryFile.sha256) {
            throw IllegalStateException(IosStrings.current.pluginsJsLoadFailed("sha256_mismatch"))
        }
        return scriptBytes.decodeToString(throwOnInvalidSequence = true) to actualSha
    }

    private fun buildAuthorizedJsBridge(
        record: PluginRecord,
        gen: Long,
        startEpoch: Long,
    ): PluginJsHostBridge {
        val grant = PluginCapabilityGrant(
            pluginId = record.id,
            versionCode = record.versionCode,
            generation = gen,
            requiredCapabilities = record.manifest.requiredCapabilities.toSet(),
            optionalCapabilities = record.manifest.optionalCapabilities.toSet(),
            grantedCapabilities = record.grantedCapabilities.toSet(),
            deniedCapabilities = record.deniedCapabilities.toSet(),
            httpDomains = record.manifest.httpDomains.toSet(),
            casSiteIds = record.manifest.casSites.map { it.id }.toSet(),
            active = true,
        )
        val registered = lifecycle.registerIfCurrent(record.id, startEpoch) { capabilityHost.registerPlugin(grant) }
        if (!registered) throw IllegalStateException(IosStrings.current.pluginsDisabledHint)
        return object : PluginJsHostBridge {
            override fun hasCapability(capId: String): Boolean =
                capabilityHost.hasCapability(record.id, capId)

            override suspend fun invoke(
                capId: String,
                method: String,
                argsJson: String,
                inUserGesture: Boolean,
            ): String = capabilityHost.invoke(
                call = PluginCapabilityCall(
                    pluginId = record.id,
                    versionCode = record.versionCode,
                    generation = gen,
                    inUserGesture = inUserGesture,
                ),
                capId = capId,
                method = method,
                argsJson = argsJson,
            )

            override fun onInvalidate(sessionId: String, appliedSeq: Long) = Unit
        }
    }

    fun dispose() {
        lifecycle.dispose()
        handoffs.clear()
        scheduleDrafts.clear()
        for (record in archiveStore.records.value) {
            jsRuntime.retirePlugin(record.id, uninstall = false)
            capabilityHost.revokePlugin(record.id, uninstall = false)
        }
        runOnMain { UIApplication.sharedApplication.idleTimerDisabled = false }
        work.cancel()
        runCatching { catalog.close() }
        runCatching { pluginHttpClient.close() }
    }

    private class IosOverlaidReview(
        val raw: PluginArchiveStore.Review,
        override val previousRecord: PluginRecord?,
    ) : PluginInstallReview {
        override val manifest: PluginManifest get() = raw.manifest
    }

    private fun overlayReview(review: PluginArchiveStore.Review): PluginInstallReview =
        IosOverlaidReview(review, review.previousRecord?.let(::applyPersistedConsent))

    private fun applyPersistedConsent(record: PluginRecord): PluginRecord =
        hostEnvironment.applyIosConsent(
            record,
            consentStore.getString(record.manifest.iosConsentKey) ?: consentStore.getString(record.id),
        )

    private fun readPackageFile(pluginId: String, path: String): ByteArray? {
        val record = archiveStore.records.value.firstOrNull { it.id == pluginId } ?: return null
        return runCatching {
            readZipEntryBytes(archiveStore.bytes(record), path, MAX_PACKAGE_BYTES)
        }.getOrNull()
    }

    private suspend fun fetchSubscriptionJson(url: String, accept: String): String {
        var currentUrl = try {
            PluginRepoUrlParser.requireSafePublicHttpsUrl(url)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException(IosStrings.current.pluginsCatalogInvalidUrl)
        }
        for (hop in 0..MAX_SUBSCRIPTION_REDIRECTS) {
            val (nextUrl, body) = executeSubscriptionStep(currentUrl, accept, allowRedirect = hop < MAX_SUBSCRIPTION_REDIRECTS)
            if (body != null) return body
            currentUrl = nextUrl ?: throw IOException(IosStrings.current.pluginsCatalogLoadFailed)
        }
        throw IOException(IosStrings.current.pluginsCatalogLoadFailed)
    }

    private suspend fun executeSubscriptionStep(
        url: String,
        accept: String,
        allowRedirect: Boolean,
    ): Pair<String?, String?> = pluginHttpClient.prepareGet(checkedIosPluginUrl(url)) {
        header(HttpHeaders.Accept, accept)
    }.execute { response ->
        val code = response.status.value
        if (code in 300..399) {
            if (!allowRedirect) throw IOException(IosStrings.current.pluginsCatalogLoadFailed)
            val location = response.headers[HttpHeaders.Location]
                ?: throw IOException(IosStrings.current.pluginsCatalogLoadFailed)
            val resolved = PluginRepoUrlParser.resolveRedirectHttpsUrl(url, location)
            return@execute resolved to null
        }
        if (!response.status.isSuccess()) {
            throw IOException(IosStrings.current.pluginsCatalogLoadFailed)
        }
        val bytes = response.bodyAsChannel().readRemaining(MAX_PACKAGE_BYTES + 1).readByteArray()
        if (bytes.size > MAX_PACKAGE_BYTES) {
            throw IOException(IosStrings.current.pluginsFileTooLarge)
        }
        null to bytes.decodeToString()
    }

    private suspend fun executePluginHttp(request: PluginHttpRequest): PluginHttpResponse =
        pluginHttpClient.prepareRequest(checkedIosPluginUrl(request.url)) {
            method = HttpMethod.parse(request.method)
            request.headers.forEach { (key, value) -> header(key, value) }
            request.body?.let { setBody(it) }
        }.execute { response ->
            val maxBytes = request.maxResponseBytes.coerceAtLeast(1)
            val bytes = response.bodyAsChannel().readRemaining(maxBytes.toLong() + 1L).readByteArray()
            val responseHeaders = response.headers.entries().associate { (k, values) ->
                k to values.joinToString(", ")
            }
            PluginHttpResponse(
                status = response.status.value,
                headers = responseHeaders,
                bodyBytes = bytes,
                mimeType = response.contentType()?.toString().orEmpty().substringBefore(';').trim(),
            )
        }

    private suspend fun exportPluginFile(name: String, mime: String, data: ByteArray): Boolean {
        val saved = IosFiles(workspace).save(name, mime, data)
        val path = iosFilePath(saved.uri)
        return shareIosFile(path)
    }

    private suspend fun sharePluginContent(title: String, text: String, blobId: String?): Boolean {
        val items = mutableListOf<Any>()
        if (text.isNotBlank()) items += text
        if (items.isEmpty() && title.isNotBlank()) {
            // Fall back to title when no body text is provided.
            items += title
        }
        if (items.isEmpty()) return false
        return withContext(Dispatchers.Main) {
            presentIos(UIActivityViewController(activityItems = items, applicationActivities = null))
        }
    }

    private suspend fun sharePluginContentWithPlugin(
        pluginId: String,
        title: String,
        text: String,
        blobId: String?,
    ): Boolean {
        if (blobId.isNullOrBlank()) {
            return sharePluginContent(title, text, blobId = null)
        }
        val stat = capabilityHost.blobCache.stat(pluginId, blobId) ?: return false
        val bytes = withContext(Dispatchers.IO) { readOwnedBlob(pluginId, blobId) } ?: return false
        val safeName = stat.name.ifBlank { "share.bin" }
            .replace('/', '_')
            .replace('\\', '_')
            .replace("..", "_")
            .take(80)
        val tempDir = NSTemporaryDirectory().trimEnd('/') + "/plugin_share/" + NSUUID().UUIDString
        val fm = NSFileManager.defaultManager
        val tempPath = "$tempDir/$safeName"
        return presentIosPluginShare(
            write = {
                withContext(Dispatchers.IO) {
                    fm.createDirectoryAtPath(tempDir, withIntermediateDirectories = true, attributes = null, error = null) &&
                        bytes.toNSData().writeToFile(tempPath, atomically = true)
                }
            },
            remove = { fm.removeItemAtPath(tempDir, null) },
        ) { remove ->
            val items = mutableListOf<Any>(NSURL.fileURLWithPath(tempPath))
            if (text.isNotBlank()) items += text
            val controller = UIActivityViewController(activityItems = items, applicationActivities = null)
            controller.completionWithItemsHandler = { _, _, _, _ -> remove() }
            presentIos(controller)
        }
    }

    private fun syncPluginReminder(
        pluginId: String,
        nextJson: String?,
        completedJson: String?,
        dismiss: Boolean,
    ): Boolean {
        if (!PLUGIN_ID_PATTERN.matches(pluginId)) return false
        val noticeId = "$IOS_PLUGIN_NOTICE_PREFIX$pluginId"
        val center = UNUserNotificationCenter.currentNotificationCenter()
        if (dismiss || nextJson == null) {
            center.removePendingNotificationRequestsWithIdentifiers(listOf(noticeId))
            center.removeDeliveredNotificationsWithIdentifiers(listOf(noticeId))
        }
        if (nextJson != null && !scheduleNextReminder(pluginId, noticeId, nextJson)) return false
        if (!completedJson.isNullOrBlank()) {
            parseJsonArgs(completedJson)?.let { addPluginNotice("$noticeId:done", pluginId, it, atMs = null) }
        }
        return true
    }

    private fun scheduleNextReminder(pluginId: String, noticeId: String, nextJson: String): Boolean {
        val obj = parseJsonArgs(nextJson) ?: return false
        val deadlineMs = obj["deadlineMs"]?.jsonPrimitive?.longOrNull
            ?: obj["endsAtMs"]?.jsonPrimitive?.longOrNull
            ?: return false
        if (deadlineMs > Clock.System.now().toEpochMilliseconds()) {
            addPluginNotice(noticeId, pluginId, obj, atMs = deadlineMs)
        } else {
            val center = UNUserNotificationCenter.currentNotificationCenter()
            center.removePendingNotificationRequestsWithIdentifiers(listOf(noticeId))
            center.removeDeliveredNotificationsWithIdentifiers(listOf(noticeId))
        }
        return true
    }

    private fun addPluginNotice(id: String, pluginId: String, obj: JsonObject, atMs: Long?) {
        val title = obj.strArg("title")?.takeIf { it.isNotBlank() } ?: IosStrings.current.pluginsTitle
        val body = obj.strArg("text").orEmpty()
        IosNotify.add(
            IosNotice(
                id = id,
                title = title,
                body = body,
                link = "xjtu://plugin/$pluginId",
                at = atMs,
                thread = "plugin",
            ),
        )
    }

    private suspend fun executeSchoolTool(
        @Suppress("UNUSED_PARAMETER") pluginId: String,
        toolName: String,
        argsJson: String,
    ): String {
        if (workspace.session == null && workspace.demo == null) {
            return buildJsonObject {
                put("ok", false)
                put("error", "not_logged_in")
                put("message", IosStrings.current.pluginsLoginRequired)
            }.toString()
        }
        val tools = workspace.agent.tools(workspace.agent.loadConfig())
        return tools.execute(toolName, argsJson)
    }

    private fun readRedactedUserProfile(): String {
        val session = workspace.session ?: return kmpPluginUserProfileError("not_logged_in")
        return kmpPluginUserProfileJson(session.cachedProfile(), workspace.accountType.name)
    }

    private suspend fun openCalendarDraft(
        title: String,
        startMs: Long,
        endMs: Long,
        location: String,
        notes: String,
    ): Boolean {
        // IosCalendarWriter only supports full owned-calendar sync; share an RFC 5545 draft for user confirmation.
        val ics = buildDraftIcs(title, startMs, endMs, location, notes)
        return exportPluginFile("event.ics", "text/calendar", ics.encodeToByteArray())
    }

    private suspend fun handleSelfTodo(pluginId: String, method: String, rawArgsJson: String): String {
        val sourceTag = "$IOS_PLUGIN_NOTICE_PREFIX$pluginId"
        val account = workspace.accountId
        val args = parseJsonArgs(rawArgsJson) ?: return pluginErrorJson("invalid_arguments")
        return when (method.trim().lowercase()) {
            "list", "open" -> listSelfTodosJson(SelfTodoStore.open(account), sourceTag)
            "all" -> listSelfTodosJson(SelfTodoStore.all(account), sourceTag)
            "create", "add" -> createSelfTodoJson(args, sourceTag, account)
            "complete", "done" -> mutateSelfTodoJson(args, sourceTag, account, delete = false)
            "delete", "remove" -> mutateSelfTodoJson(args, sourceTag, account, delete = true)
            else -> pluginErrorJson("unsupported_method")
        }
    }

    private fun listSelfTodosJson(items: List<SelfTodo>, sourceTag: String): String = buildJsonObject {
        put("ok", true)
        put("todos", buildJsonArray {
            items.filter { it.source == sourceTag }.forEach { add(it.toSummaryJson()) }
        })
    }.toString()

    private fun createSelfTodoJson(args: JsonObject, sourceTag: String, account: String): String {
        val title = args.strArg("title")?.trim().orEmpty()
        if (title.isEmpty()) return pluginErrorJson("invalid_arguments")
        val content = args.strArg("content").orEmpty()
        val dueRaw = args.strArg("due") ?: args.strArg("dueDate")
        val parsedDue = dueRaw?.takeIf { it.isNotBlank() }?.let { SelfTodoRules.parseDue(it) }
        val created = SelfTodoStore.create(
            title = title,
            content = content,
            dueDate = parsedDue?.first,
            source = sourceTag,
            allDay = parsedDue?.second ?: false,
            account = account,
        ) ?: return pluginErrorJson("invalid_arguments")
        return buildJsonObject {
            put("ok", true)
            put("todo", created.toSummaryJson())
        }.toString()
    }

    private fun mutateSelfTodoJson(
        args: JsonObject,
        sourceTag: String,
        account: String,
        delete: Boolean,
    ): String {
        val id = args.strArg("id")?.trim().orEmpty()
        val target = SelfTodoStore.all(account).firstOrNull { it.id == id && it.source == sourceTag }
            ?: return pluginErrorJson("not_found")
        if (delete) SelfTodoStore.delete(target.id, account) else SelfTodoStore.complete(target.id, account)
        return buildJsonObject {
            put("ok", true)
            put("id", target.id)
        }.toString()
    }

    private suspend fun readPluginPdf(pluginId: String, blobId: String?, pageIndex: Int?): String =
        withContext(Dispatchers.IO) {
            if (blobId.isNullOrBlank()) return@withContext pluginErrorJson("blob_not_found")
            val bytes = readOwnedBlob(pluginId, blobId) ?: return@withContext pluginErrorJson("blob_not_found")
            val document = runCatching { PDFDocument(data = bytes.toNSData()) }.getOrNull()
                ?: return@withContext pluginErrorJson("pdf_invalid")
            val pageCount = document.pageCount.toInt()
            if (pageCount <= 0) return@withContext pluginErrorJson("pdf_invalid")
            val (text, truncated) = extractPdfText(document, pageCount, pageIndex)
                ?: return@withContext pluginErrorJson("page_out_of_range")
            buildJsonObject {
                put("ok", true)
                put("pageCount", pageCount)
                put("text", text)
                if (truncated) put("truncated", true)
            }.toString()
        }

    private fun extractPdfText(document: PDFDocument, pageCount: Int, pageIndex: Int?): Pair<String, Boolean>? {
        if (pageIndex != null) {
            if (pageIndex !in 0 until pageCount) return null
            val raw = document.pageAtIndex(pageIndex.toULong())?.string.orEmpty()
            return raw.take(MAX_PDF_TEXT_CHARS) to (raw.length > MAX_PDF_TEXT_CHARS)
        }
        val out = StringBuilder()
        var truncated = false
        for (i in 0 until pageCount) {
            val pageText = document.pageAtIndex(i.toULong())?.string.orEmpty()
            if (pageText.isEmpty()) continue
            val sep = if (out.isNotEmpty()) "\n\n" else ""
            val remaining = MAX_PDF_TEXT_CHARS - out.length - sep.length
            if (remaining <= 0) {
                truncated = true
                break
            }
            out.append(sep)
            if (pageText.length > remaining) {
                out.append(pageText.substring(0, remaining))
                truncated = true
                break
            }
            out.append(pageText)
        }
        return out.toString() to truncated
    }

    private suspend fun handleImageOps(pluginId: String, method: String, rawArgsJson: String): String =
        withContext(Dispatchers.IO) {
            val args = parseJsonArgs(rawArgsJson) ?: return@withContext pluginErrorJson("invalid_arguments")
            val blobId = args.strArg("blobId")?.takeIf { it.isNotBlank() }
                ?: return@withContext pluginErrorJson("invalid_arguments")
            val stat = capabilityHost.blobCache.stat(pluginId, blobId)
                ?: return@withContext pluginErrorJson("blob_not_found")
            val bytes = readOwnedBlob(pluginId, blobId) ?: return@withContext pluginErrorJson("blob_not_found")
            val image = UIImage.imageWithData(bytes.toNSData())
                ?: return@withContext pluginErrorJson("image_invalid")
            when (method.trim().lowercase()) {
                "inspect", "info", "size", "stat" -> inspectImageJson(image, bytes.size, stat.mimeType)
                "resize" -> resizeImageJson(pluginId, image, args)
                else -> pluginErrorJson("unsupported_method")
            }
        }

    private fun inspectImageJson(image: UIImage, sizeBytes: Int, mimeType: String): String {
        val (width, height) = imagePixelSize(image)
        if (width < 1 || height < 1) return pluginErrorJson("image_invalid")
        return buildJsonObject {
            put("ok", true)
            put("width", width)
            put("height", height)
            put("sizeBytes", sizeBytes)
            put("mimeType", mimeType)
        }.toString()
    }

    private fun resizeImageJson(pluginId: String, image: UIImage, args: JsonObject): String {
        val (srcW, srcH) = imagePixelSize(image)
        if (!canResizeIosPluginImage(srcW, srcH)) return pluginErrorJson("image_invalid")
        val (targetW, targetH) = resolveTargetImageSize(srcW, srcH, args)
            ?: return pluginErrorJson("invalid_arguments")
        val pngBytes = renderResizedPng(image, targetW, targetH) ?: return pluginErrorJson("encode_failed")
        val outStat = try {
            capabilityHost.blobCache.put(pluginId, pngBytes, "image/png", "resized.png")
        } catch (_: IllegalArgumentException) {
            return pluginErrorJson("quota_exceeded")
        }
        return buildJsonObject {
            put("ok", true)
            put("width", targetW)
            put("height", targetH)
            put("blob", buildJsonObject {
                put("blobId", outStat.blobId)
                put("size", outStat.size)
                put("mimeType", outStat.mimeType)
                put("name", outStat.name)
                put("createdAtMs", outStat.createdAtMs)
            })
        }.toString()
    }

    private fun imagePixelSize(image: UIImage): Pair<Int, Int> {
        val scale = image.scale.takeIf { it > 0.0 } ?: 1.0
        return image.size.useContents { (this.width * scale).roundToInt() to (this.height * scale).roundToInt() }
    }

    private fun resolveTargetImageSize(srcW: Int, srcH: Int, args: JsonObject): Pair<Int, Int>? {
        val reqW = args.intArg("width")
        val reqH = args.intArg("height")
        val maxEdge = args.intArg("maxEdge")
        return when {
            reqW != null && reqH != null ->
                (reqW to reqH).takeIf { reqW in 1..MAX_IMAGE_DIMENSION && reqH in 1..MAX_IMAGE_DIMENSION }
            reqW != null -> reqW.takeIf { it in 1..MAX_IMAGE_DIMENSION }?.let {
                it to (srcH.toDouble() * it / srcW).roundToInt().coerceIn(1, MAX_IMAGE_DIMENSION)
            }
            reqH != null -> reqH.takeIf { it in 1..MAX_IMAGE_DIMENSION }?.let {
                (srcW.toDouble() * it / srcH).roundToInt().coerceIn(1, MAX_IMAGE_DIMENSION) to it
            }
            maxEdge != null -> maxEdge.takeIf { it in 1..MAX_IMAGE_DIMENSION }?.let { edge ->
                val ratio = minOf(1.0, edge.toDouble() / maxOf(srcW, srcH))
                (srcW * ratio).roundToInt().coerceIn(1, MAX_IMAGE_DIMENSION) to
                    (srcH * ratio).roundToInt().coerceIn(1, MAX_IMAGE_DIMENSION)
            }
            else -> null
        }
    }

    private fun renderResizedPng(image: UIImage, targetW: Int, targetH: Int): ByteArray? {
        val target = CGSizeMake(targetW.toDouble(), targetH.toDouble())
        val bounds = CGRectMake(0.0, 0.0, targetW.toDouble(), targetH.toDouble())
        UIGraphicsBeginImageContextWithOptions(target, false, 1.0)
        val rendered = try {
            image.drawInRect(bounds)
            UIGraphicsGetImageFromCurrentImageContext()
        } finally {
            UIGraphicsEndImageContext()
        }
        return rendered?.let { UIImagePNGRepresentation(it) }?.toByteArray()
    }

    private suspend fun handoffToAgent(pluginId: String, prompt: String, contextJson: String): Boolean {
        if (!PLUGIN_ID_PATTERN.matches(pluginId)) return false
        val boundedPrompt = prompt.trim().take(MAX_HANDOFF_PROMPT_CHARS)
        if (boundedPrompt.isEmpty()) return false
        val context = contextJson.take(MAX_HANDOFF_CONTEXT_CHARS).takeIf { it.isNotBlank() }
        return withContext(Dispatchers.Main) {
            handoffs.request(pluginId, boundedPrompt, context) {
                IosPluginSignals.bumpAgentHandoff()
                openRouteCallback(AppRoute.Agent)
            }
        }
    }

    fun consumePendingAgentHandoff(): Boolean = handoffs.consume()

    private fun handleHomeShortcut(pluginId: String, method: String, rawArgsJson: String): String {
        val args = parseJsonArgs(rawArgsJson) ?: return pluginErrorJson("invalid_arguments")
        return when (method.trim().lowercase()) {
            "list", "get" -> buildJsonObject {
                put("ok", true)
                put("pins", buildJsonArray { readHomePins(pluginId).forEach { add(JsonPrimitive(it)) } })
            }.toString()
            "pin", "pinpage", "add", "create" -> updateHomePin(pluginId, args, add = true)
            "unpin", "remove", "delete" -> updateHomePin(pluginId, args, add = false)
            else -> pluginErrorJson("unsupported_method")
        }
    }

    private fun updateHomePin(pluginId: String, args: JsonObject, add: Boolean): String {
        val target = resolveShortcutTarget(pluginId, args)
        if (!isSafeShortcutTarget(pluginId, target)) return pluginErrorJson("route_not_allowed")
        val canonicalRouteId = canonicalShortcutRouteId(pluginId, target)
        val current = readHomePins(pluginId).toMutableList()
        val settingsPinned = (iosSettings.pinnedQuickRoutes ?: HomeQuickRoutes.defaults(IOS_OPENABLE_ROUTE_IDS)).toMutableList()
        if (add) {
            if (target !in current && current.size >= MAX_HOME_PINS_PER_PLUGIN) {
                return pluginErrorJson("quota_exceeded")
            }
            if (target !in current) current += target
            if (canonicalRouteId !in settingsPinned) settingsPinned += canonicalRouteId
        } else {
            current.removeAll { it == target || it == canonicalRouteId }
            settingsPinned.removeAll { it == canonicalRouteId || it == target }
        }
        val encoded = buildJsonArray { current.forEach { add(JsonPrimitive(it)) } }.toString()
        homePinsStore.putString(pluginId, encoded)
        iosSettings.pinnedQuickRoutes = settingsPinned
        IosPluginSignals.bumpHomePins()
        return buildJsonObject {
            put("ok", true)
            put("target", target)
            put("pins", buildJsonArray { current.forEach { add(JsonPrimitive(it)) } })
        }.toString()
    }

    /** Only remove shortcuts the editor actually showed, even while the plugin catalog is loading. */
    fun onHomePinsEdited(removedIds: Set<String>) {
        if (removedIds.isEmpty()) return IosPluginSignals.bumpHomePins()
        for (pluginId in homePinsStore.keys()) {
            val existing = readStoredHomePins(pluginId)
            val filtered = existing.filterNot { target ->
                target in removedIds || canonicalShortcutRouteId(pluginId, target) in removedIds
            }
            if (filtered.size != existing.size) {
                if (filtered.isEmpty()) {
                    homePinsStore.remove(pluginId)
                } else {
                    val encoded = buildJsonArray { filtered.forEach { add(JsonPrimitive(it)) } }.toString()
                    homePinsStore.putString(pluginId, encoded)
                }
            }
        }
        IosPluginSignals.bumpHomePins()
    }

    private fun defaultPluginRouteId(pluginId: String): String {
        val record = archiveStore.records.value.firstOrNull { it.id == pluginId }
            ?: return AppRoute.Plugin(pluginId).id
        if (record.manifest.isWeb) return AppRoute.PluginWeb(pluginId).id
        val pageId = (record.manifest.pages.firstOrNull { it.shortcut }
            ?: record.manifest.pages.firstOrNull())?.id.orEmpty()
        return AppRoute.Plugin(pluginId, pageId).id
    }

    private fun canonicalShortcutRouteId(pluginId: String, target: String): String {
        if (target == "$IOS_PLUGIN_NOTICE_PREFIX$pluginId") {
            return defaultPluginRouteId(pluginId)
        }
        val parsed = appRouteOf(target)
        if (parsed is AppRoute.Plugin && parsed.page.isEmpty()) {
            return defaultPluginRouteId(parsed.pluginId)
        }
        return parsed?.id ?: target
    }

    private fun readStoredHomePins(pluginId: String): List<String> {
        val raw = homePinsStore.getString(pluginId) ?: return emptyList()
        val array = runCatching { Json.parseToJsonElement(raw) as? JsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it.isNotBlank() }
    }

    private fun readHomePins(pluginId: String): List<String> {
        val stored = readStoredHomePins(pluginId)
        val settingsPins = iosSettings.pinnedQuickRoutes?.toSet() ?: return stored
        return stored.filter { target ->
            val routeId = canonicalShortcutRouteId(pluginId, target)
            routeId in settingsPins || target in settingsPins
        }
    }

    private fun resolveShortcutTarget(pluginId: String, args: JsonObject): String =
        args.strArg("route")?.trim()?.takeIf { it.isNotEmpty() }
            ?: args.strArg("target")?.trim()?.takeIf { it.isNotEmpty() }
            ?: args.strArg("id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: "$IOS_PLUGIN_NOTICE_PREFIX$pluginId"

    private fun isSafeShortcutTarget(pluginId: String, target: String): Boolean {
        if (target == "$IOS_PLUGIN_NOTICE_PREFIX$pluginId") return true
        val baseId = target.substringBefore('?').substringBefore('/')
        return baseId in PluginCapabilityMatrix.SAFE_OPENABLE_ROUTE_IDS && appRouteOf(target) != null
    }

    private suspend fun handleCustomScheduleDraft(pluginId: String, method: String, rawArgsJson: String): String {
        val epoch = lifecycle.activeEpoch(pluginId) ?: return pluginErrorJson("session_expired")
        val args = parseJsonArgs(rawArgsJson) ?: return pluginErrorJson("invalid_arguments")
        return withContext(Dispatchers.Main) {
            if (!scheduleDrafts.isCurrent(pluginId, epoch)) return@withContext pluginErrorJson("session_expired")
            when (method.trim().lowercase()) {
                "create", "draft", "open", "propose", "add", "save" -> saveScheduleDraftJson(pluginId, epoch, args, rawArgsJson)
                "get", "read", "latest" -> buildJsonObject {
                    put("ok", true)
                    put("draft", scheduleDrafts.read(pluginId) ?: JsonNull)
                }.toString()
                "clear", "delete", "remove" -> {
                    scheduleDrafts.clear(pluginId)
                    buildJsonObject { put("ok", true) }.toString()
                }
                else -> pluginErrorJson("unsupported_method")
            }
        }
    }

    private fun saveScheduleDraftJson(pluginId: String, epoch: Long, args: JsonObject, rawArgsJson: String): String {
        if (rawArgsJson.encodeToByteArray().size > MAX_SCHEDULE_DRAFT_BYTES) {
            return pluginErrorJson("payload_too_large")
        }
        val title = (args.strArg("title") ?: args.strArg("summary"))?.trim().orEmpty()
        if (title.isEmpty()) return pluginErrorJson("invalid_arguments")
        val draft = buildJsonObject {
            put("pluginId", pluginId)
            put("title", title.take(MAX_DRAFT_TITLE_CHARS))
            put("payload", args)
            put("createdAtMs", Clock.System.now().toEpochMilliseconds())
        }
        if (!scheduleDrafts.offer(pluginId, epoch, draft)) return pluginErrorJson("session_expired")
        IosPluginSignals.bumpScheduleDraft()
        openRouteCallback(AppRoute.Schedule)
        return buildJsonObject {
            put("ok", true)
            put("opened", true)
            put("pluginId", pluginId)
        }.toString()
    }

    /** The schedule page still requires the user to confirm the draft before saving. */
    fun consumePendingScheduleDraft(): CustomCourseDraft? {
        val wrapper = scheduleDrafts.consume() ?: return null
        val payload = wrapper["payload"] as? JsonObject ?: wrapper
        val title = (wrapper.strArg("title") ?: payload.strArg("title") ?: payload.strArg("courseName")).orEmpty()
        if (title.isBlank()) return null
        val weeks = (payload["weeks"] as? JsonArray ?: payload["selectedWeeks"] as? JsonArray)
            ?.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
            ?.toSet()
            .orEmpty()
        return CustomCourseDraft(
            courseName = title.take(MAX_DRAFT_TITLE_CHARS),
            location = payload.strArg("location").orEmpty(),
            note = (payload.strArg("note") ?: payload.strArg("notes")).orEmpty(),
            dayOfWeek = (payload.intArg("dayOfWeek") ?: 1).coerceIn(1, 7),
            startHour = (payload.intArg("startHour") ?: 8).coerceIn(0, 23),
            startMinute = (payload.intArg("startMinute") ?: 0).coerceIn(0, 59),
            endHour = (payload.intArg("endHour") ?: 9).coerceIn(0, 24),
            endMinute = (payload.intArg("endMinute") ?: 0).coerceIn(0, 59),
            selectedWeeks = weeks,
        )
    }

    private fun readOwnedBlob(pluginId: String, blobId: String): ByteArray? {
        val cache = capabilityHost.blobCache
        val stat = cache.stat(pluginId, blobId) ?: return null
        if (stat.size < 0L || stat.size > PluginHttpCapability.MAX_BLOB_RESPONSE_BYTES.toLong()) return null
        val total = stat.size.toInt()
        val out = ByteArray(total)
        var offset = 0
        while (offset < total) {
            val want = minOf(PluginBlobCache.MAX_RANGE_BYTES, total - offset)
            val chunk = cache.readRange(pluginId, blobId, offset.toLong(), want) ?: return null
            if (chunk.isEmpty()) break
            chunk.copyInto(out, destinationOffset = offset)
            offset += chunk.size
        }
        return if (offset == total) out else out.copyOf(offset)
    }

    private fun buildDraftIcs(
        title: String,
        startMs: Long,
        endMs: Long,
        location: String,
        notes: String,
    ): String {
        val lines = mutableListOf(
            "BEGIN:VCALENDAR",
            "VERSION:2.0",
            "PRODID:-//XJTU Toolbox//iOS Plugin Host//EN",
            "CALSCALE:GREGORIAN",
            "BEGIN:VEVENT",
            "UID:draft-$startMs@xjtu-toolbox",
            "DTSTAMP:${formatIcsUtc(Clock.System.now().toEpochMilliseconds())}",
            "DTSTART:${formatIcsUtc(startMs)}",
            "DTEND:${formatIcsUtc(maxOf(startMs, endMs))}",
            "SUMMARY:${escapeIcsText(title)}",
        )
        if (location.isNotBlank()) lines += "LOCATION:${escapeIcsText(location)}"
        if (notes.isNotBlank()) lines += "DESCRIPTION:${escapeIcsText(notes)}"
        lines += "END:VEVENT"
        lines += "END:VCALENDAR"
        return lines.joinToString("\r\n", postfix = "\r\n") { foldIcsLine(it) }
    }

    private fun formatIcsUtc(epochMs: Long): String {
        val dt = Instant.fromEpochMilliseconds(epochMs).toLocalDateTime(TimeZone.UTC)
        return dt.year.toString().padStart(4, '0') +
            formatTwoDigits(dt.month.ordinal + 1) +
            formatTwoDigits(dt.day) +
            "T" +
            formatTwoDigits(dt.hour) +
            formatTwoDigits(dt.minute) +
            formatTwoDigits(dt.second) +
            "Z"
    }

    private fun escapeIcsText(value: String): String = buildString(value.length) {
        val normalized = value.replace("\r\n", "\n").replace('\r', '\n')
        for (ch in normalized) {
            when (ch) {
                '\\' -> append("\\\\")
                ';' -> append("\\;")
                ',' -> append("\\,")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

    private fun parseJsonArgs(rawArgsJson: String): JsonObject? {
        if (rawArgsJson.isBlank()) return JsonObject(emptyMap())
        return runCatching { Json.parseToJsonElement(rawArgsJson) as? JsonObject }.getOrNull()
    }

    private fun JsonObject.strArg(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.intArg(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

    private fun SelfTodo.toSummaryJson(): JsonObject = buildJsonObject {
        put("id", id)
        put("title", title)
        put("content", content)
        if (dueDate == null) put("dueDate", JsonNull) else put("dueDate", dueDate)
        put("done", done)
        put("source", source)
    }

    private fun pluginErrorJson(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()
}

@Composable
internal fun IosPluginsPage(context: IosPageContext) {
    val host = rememberIosPluginHost(context)
    MobilePluginsPage(
        host = host,
        onBack = context.back,
        onOpenDetail = { pluginId -> context.open(AppRoute.PluginDetail(pluginId)) },
    )
}

@Composable
internal fun IosPluginDetailPage(context: IosPageContext, pluginId: String) {
    val host = rememberIosPluginHost(context)
    MobilePluginDetailScreen(
        host = host,
        pluginId = pluginId,
        onBack = context.back,
    )
}

@Composable
internal fun IosPluginToolsPage(context: IosPageContext, pluginId: String) {
    val host = rememberIosPluginHost(context)
    MobilePluginToolsScreen(
        host = host,
        pluginId = pluginId,
        onBack = context.back,
    )
}

@Composable
internal fun IosPluginWebPage(context: IosPageContext, pluginId: String) {
    val host = rememberIosPluginHost(context)
    var session by remember(host, pluginId) { mutableStateOf<PluginArchiveStore.WebSession?>(null) }
    var error by remember(host, pluginId) { mutableStateOf<String?>(null) }
    var targetUrl by remember(host, pluginId) { mutableStateOf<String?>(null) }
    var title by remember(host, pluginId) { mutableStateOf(IosStrings.current.pluginsWebTitle) }

    LaunchedEffect(host, pluginId) {
        error = null
        targetUrl = null
        try {
            val opened = withContext(Dispatchers.IO) { host.archiveStore.openWeb(pluginId) }
            title = opened.record.manifest.name.ifBlank { IosStrings.current.pluginsWebTitle }
            if (context.demo != null && opened.record.webVpnEnabled()) {
                error = IosStrings.current.pluginsWebDemoVpnBlocked
                return@LaunchedEffect
            }
            val target = opened.record.webTarget(
                gatewayOrigin = IOS_WEBVPN_GATEWAY_ORIGIN,
                throughGateway = iosWebVpn::toVpnUrl,
                demo = context.demo != null,
            )
            session = opened
            targetUrl = target.url
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            error = failure.message?.takeIf { it.isNotBlank() } ?: IosStrings.current.commonLoadFailed
        }
    }

    val activeSession = session
    LaunchedEffect(activeSession) {
        if (activeSession != null) {
            activeSession.awaitRemoval()
            context.back()
        }
    }

    val url = targetUrl
    if (url != null && error == null) {
        IosBrowserPage(context, AppRoute.Browser(url = url, external = true))
    } else {
        PluginWebStatusPage(
            title = title,
            error = error,
            onBack = context.back,
        )
    }
}

@Composable
internal fun IosPluginRunPage(context: IosPageContext, pluginId: String, pageId: String) {
    val host = rememberIosPluginHost(context)
    var reloadTick by remember(host, pluginId, pageId) { mutableIntStateOf(0) }
    var readyRecord by remember(host, pluginId, pageId, reloadTick) { mutableStateOf<PluginRecord?>(null) }
    var loadError by remember(host, pluginId, pageId, reloadTick) { mutableStateOf<String?>(null) }

    val recordSnapshot = host.records.firstOrNull { it.id == pluginId }
    val title = recordSnapshot?.manifest?.pageTitle(pageId)?.ifBlank { recordSnapshot.manifest.name }
        ?: IosStrings.current.pluginsTitle

    LaunchedEffect(host, pluginId, pageId, reloadTick) {
        readyRecord = null
        loadError = null
        try {
            if (host.records.isEmpty()) host.refresh()
            val record = host.records.firstOrNull { it.id == pluginId }
                ?: throw IllegalStateException(IosStrings.current.pluginsNotFound)
            host.ensureJsLoaded(record, forceReload = reloadTick > 0)
            readyRecord = record
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Throwable) {
            loadError = IosStrings.current.pluginsJsLoadFailed(
                failure.message?.takeIf { it.isNotBlank() } ?: IosStrings.current.commonUnknownReason,
            )
        }
    }

    DisposableEffect(host, pluginId) {
        onDispose {
            host.screenUxLeases.releasePlugin(pluginId)
        }
    }

    val loaded = readyRecord
    if (loaded != null && loadError == null) {
        val targetPage = pageId.ifBlank { loaded.manifest.pages.firstOrNull()?.id.orEmpty() }
        PluginJsPageScreen(
            title = loaded.manifest.pageTitle(targetPage),
            runtime = host.jsRuntime,
            pluginId = loaded.id,
            pageId = targetPage,
            screenUxLeases = host.screenUxLeases,
            onBack = context.back,
            onReload = { reloadTick++ },
        )
    } else {
        PluginWebStatusPage(
            title = title,
            error = loadError,
            onBack = context.back,
        )
    }
}
