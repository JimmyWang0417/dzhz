package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.plugin.desktopPluginHttpEngine
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.StoreWriteGate
import com.xjtu.toolbox.platform.dataRootDir
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.plugin.ArtifactSelectionResult
import com.xjtu.toolbox.plugin.DocumentPluginHost
import com.xjtu.toolbox.plugin.InspectedPackage
import com.xjtu.toolbox.plugin.KtorPluginCatalog
import com.xjtu.toolbox.plugin.MAX_PACKAGE_BYTES
import com.xjtu.toolbox.plugin.MAX_PACKAGE_ENTRIES
import com.xjtu.toolbox.plugin.MAX_PLUGIN_DOWNLOAD_BYTES
import com.xjtu.toolbox.plugin.MarketArtifactSelector
import com.xjtu.toolbox.plugin.MarketEntry
import com.xjtu.toolbox.plugin.MarketIndex
import com.xjtu.toolbox.plugin.MobilePluginManagement
import com.xjtu.toolbox.plugin.PluginArchiveStore
import com.xjtu.toolbox.plugin.PluginCatalog
import com.xjtu.toolbox.plugin.PluginCatalogSettings
import com.xjtu.toolbox.plugin.PluginFiles
import com.xjtu.toolbox.plugin.PluginHostEnvironment
import com.xjtu.toolbox.plugin.PluginInstallReview
import com.xjtu.toolbox.plugin.PluginJsPageScreen
import com.xjtu.toolbox.plugin.PluginJsRuntime
import com.xjtu.toolbox.plugin.PluginManifest
import com.xjtu.toolbox.plugin.PluginRecord
import com.xjtu.toolbox.plugin.PluginSubscriptionStore
import com.xjtu.toolbox.plugin.PluginUpdateSource
import com.xjtu.toolbox.plugin.PluginWebStatusPage
import com.xjtu.toolbox.plugin.inspectPluginPackage
import com.xjtu.toolbox.plugin.isSafePluginPath
import com.xjtu.toolbox.plugin.requireCurrent
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.plugin.webVpnLocked
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.webvpn.WebVpnUtil
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.toPaddingValues
import io.github.dzhz.ui.theme.DzhzTheme
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.util.zip.CRC32
import java.util.zip.Inflater
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image

/** Matches `:app`'s `versionCode` (120) so market/manifest version gates align on desktop. */
internal const val DESKTOP_HOST_VERSION: Int = 120

private const val PLUGIN_API_VERSION: Int = 2
private const val MARKET_CACHE_FILE_NAME: String = "market_cache.txt"
private const val MAX_AVATAR_BYTES: Int = 2 * 1024 * 1024
private const val MAX_AVATAR_EDGE = 1_024
private const val MAX_AVATAR_PIXELS = 512L * 512
private const val MAX_AVATAR_CACHE_ENTRIES: Int = 64
private const val CAPABILITY_DECISIONS_STORE: String = "plugin_capabilities_desktop"

// Desktop opens web links externally and manages document packages. None of these
// runtimes exposes the shared capability bridge to plugin code.
private val desktopPluginEnvironment = PluginHostEnvironment(
    platform = "desktop",
    supportedRuntimes = setOf("web", "web-ui", "declarative"),
    hostVersionCode = DESKTOP_HOST_VERSION,
    supportedCapabilities = emptySet(),
    jsEnabledByChannel = false,
)

internal fun desktopUnsupportedManifestReason(manifest: PluginManifest): String? = when (manifest.type) {
    in desktopPluginEnvironment.supportedRuntimes -> {
        val missing = desktopPluginEnvironment.missingCapabilities(manifest.type, manifest.requiredCapabilities)
        if (missing.isEmpty()) null else CoreStrings.current.pluginInstallMissingRequired(
            missing.joinToString(CommonStrings.current.listSeparator),
        )
    }
    "dex" -> DesktopStrings.current.pluginDesktopDexUnsupported
    "js" -> DesktopStrings.current.pluginDesktopJsUnsupported
    else -> DesktopStrings.current.pluginDesktopRuntimeUnsupported(manifest.type)
}

private fun PluginManifest.desktopGrants(granted: List<String>): List<String> =
    granted - desktopPluginEnvironment.missingCapabilities(type, granted).toSet()

private val DESKTOP_SAFE_FILE_KEY = Regex("^[A-Za-z0-9._-]{1,128}$")

private object JvmZipCodec : BoundedZip.Codec {
    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        if (previous == 0u) {
            val crc = CRC32()
            crc.update(chunk, 0, count)
            return crc.value.toUInt()
        }
        var crc = previous.inv()
        for (i in 0 until count) {
            crc = crc xor (chunk[i].toInt() and 0xFF).toUInt()
            repeat(8) {
                val mask = if (crc and 1u != 0u) 0xEDB88320u else 0u
                crc = (crc shr 1) xor mask
            }
        }
        return crc.inv()
    }

    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input, offset, length)
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) {
                    emit(buffer, count)
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
        } finally {
            inflater.end()
        }
    }
}

internal class DesktopPluginFiles(private val rootProvider: () -> File) : PluginFiles {
    fun directory(): File = rootProvider().apply { mkdirs() }

    private fun safeFile(key: String): File {
        require(key != "." && key != ".." && DESKTOP_SAFE_FILE_KEY.matches(key)) {
            "Invalid plugin storage key" // l10n-ignore
        }
        return File(directory(), key)
    }

    override fun read(key: String, limit: Int): ByteArray? {
        val path = safeFile(key).toPath()
        val attributes = try {
            Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return null
        }
        // A failed read must stop refresh before it can treat every archive as orphaned.
        if (!attributes.isRegularFile || attributes.size() > limit) throw IOException("plugin_file_invalid")
        return Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            val expected = attributes.size().toInt()
            val bytes = input.readNBytes(expected)
            if (bytes.size != expected || input.read() != -1) throw IOException("plugin_file_changed")
            bytes
        }
    }

    override fun replace(key: String, bytes: ByteArray) {
        check(StoreWriteGate.allowsWrites) { "store_read_only" }
        val target = safeFile(key)
        val tmp = File(target.parentFile, ".${target.name}.${System.nanoTime()}.tmp")
        try {
            tmp.writeBytes(bytes)
            runCatching {
                Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------"))
            }
            try {
                Files.move(
                    tmp.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete()
        }
    }

    override fun remove(key: String) {
        check(StoreWriteGate.allowsWrites) { "store_read_only" }
        safeFile(key).delete()
    }

    override fun names(): List<String> =
        directory().listFiles()?.filter { it.isFile }?.map { it.name }.orEmpty()

    fun sizeOf(key: String): Long? =
        runCatching { safeFile(key).takeIf { it.isFile }?.length() }.getOrNull()

    fun clearTemporaryFiles(): Int {
        if (!StoreWriteGate.allowsWrites) return 0
        var removed = 0
        directory().listFiles()?.forEach { file ->
            if (file.isFile && file.name.endsWith(".tmp") && file.delete()) {
                removed++
            }
        }
        return removed
    }
}

private data class DesktopCapabilityDecision(
    val granted: List<String>,
    val denied: List<String>,
    val updateSource: String,
)

internal class DesktopCapabilityDecisionStore(
    private val store: KeyValueStore = keyValueStore(CAPABILITY_DECISIONS_STORE),
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutation = Mutex()

    private fun versionKey(id: String, versionCode: Int) = "$id:$versionCode"

    private fun get(record: PluginRecord): DesktopCapabilityDecision? {
        val raw = store.getString(versionKey(record.id, record.versionCode)) ?: store.getString(record.id) ?: return null
        val obj = runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
        val versionCode = (obj["versionCode"] as? JsonPrimitive)?.intOrNull ?: return null
        if (versionCode != record.versionCode) return null
        val granted = obj.stringList("granted")
        val denied = obj.stringList("denied")
        val updateSource = (obj["updateSource"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        return DesktopCapabilityDecision(granted, denied, updateSource)
    }

    fun applyDecision(record: PluginRecord): PluginRecord {
        val decision = get(record)
        return record.copy(
            grantedCapabilities = record.manifest.desktopGrants(decision?.granted ?: record.grantedCapabilities),
            deniedCapabilities = decision?.denied ?: record.deniedCapabilities,
            updateSource = decision?.updateSource ?: record.updateSource,
        )
    }

    // The registry selects the active version. Serialize staging through commit so a stale
    // review cannot overwrite or roll back the decisions of a concurrent successful install.
    suspend fun commit(
        archive: PluginArchiveStore,
        review: PluginArchiveStore.Review,
        granted: List<String>,
        denied: List<String>,
        updateSource: String,
    ) = mutation.withLock {
        review.requireCurrent(archive.records.value)
        val manifest = review.manifest
        check(review.previousRecord?.versionCode != manifest.versionCode)
        val key = versionKey(manifest.id, manifest.versionCode)
        val payload = buildJsonObject {
            put("versionCode", manifest.versionCode)
            put("granted", buildJsonArray {
                manifest.desktopGrants(granted).distinct().forEach { add(JsonPrimitive(it)) }
            })
            put("denied", buildJsonArray { denied.distinct().forEach { add(JsonPrimitive(it)) } })
            put("updateSource", updateSource)
        }
        store.putStringDurably(key, payload.toString())
        try {
            archive.commit(review)
        } catch (failure: Throwable) {
            runCatching { store.putStringDurably(key, null) }
            throw failure
        }
        removeObsolete(manifest.id, keep = key)
    }

    suspend fun uninstall(
        archive: PluginArchiveStore,
        pluginId: String,
        bindSource: (String, PluginUpdateSource) -> Unit,
    ): Exception? = mutation.withLock {
        archive.update(pluginId) { null }
        removeObsolete(pluginId, keep = null)
        // Reset before a reinstall can take the lock. The archive removal is already committed.
        try {
            bindSource(pluginId, PluginUpdateSource.Market)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            e
        }
    }

    private fun removeObsolete(pluginId: String, keep: String?) {
        // Cleanup of old versions and the legacy key must not fail an already committed install.
        runCatching {
            store.keys().filter { it != keep && (it == pluginId || it.startsWith("$pluginId:")) }
                .forEach(store::remove)
        }
    }

    private fun JsonObject.stringList(key: String): List<String> =
        (this[key] as? JsonArray)
            ?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull }.getOrNull() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
}

internal fun decodeDesktopPluginAvatar(bytes: ByteArray): ImageBitmap? {
    if (bytes.isEmpty() || bytes.size > MAX_AVATAR_BYTES) return null
    // Check the header before allocating pixels. The compressed byte limit alone cannot bound
    // the 64-entry cache, which needs only a small image for each 30 dp avatar.
    Data.makeFromBytes(bytes).use { data ->
        Codec.makeFromData(data).use { codec ->
            val width = codec.width
            val height = codec.height
            if (width !in 1..MAX_AVATAR_EDGE || height !in 1..MAX_AVATAR_EDGE ||
                width.toLong() * height > MAX_AVATAR_PIXELS
            ) return null
        }
    }
    return Image.makeFromEncoded(bytes).use { it.toComposeImageBitmap() }
}

private object DesktopPluginBackend {
    val work: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val files: DesktopPluginFiles = DesktopPluginFiles { File(dataRootDir(), "plugins") }
    val decisions: DesktopCapabilityDecisionStore = DesktopCapabilityDecisionStore()
    val subscriptions: PluginSubscriptionStore by lazy {
        PluginSubscriptionStore(
            store = keyValueStore("plugin_subscriptions"),
            fetchJson = PluginSubscriptionStore.defaultFetchJson(::desktopPluginHttpEngine),
        )
    }
    val catalogClient: KtorPluginCatalog by lazy {
        KtorPluginCatalog(
            engine = desktopPluginHttpEngine(),
            read = { files.read(MARKET_CACHE_FILE_NAME, MAX_PACKAGE_BYTES.toInt())?.decodeToString() },
            write = { text -> files.replace(MARKET_CACHE_FILE_NAME, text.encodeToByteArray()) },
        )
    }
    val store: PluginArchiveStore by lazy {
        PluginArchiveStore(
            files = files,
            hostVersion = DESKTOP_HOST_VERSION,
            inspect = ::inspectArchive,
            unsupported = ::desktopUnsupportedManifestReason,
        )
    }
    private val avatarCache = object : LinkedHashMap<String, ImageBitmap?>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ImageBitmap?>?): Boolean =
            size > MAX_AVATAR_CACHE_ENTRIES
    }

    fun inspectArchive(bytes: ByteArray): InspectedPackage {
        val zip = BoundedZip(bytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, JvmZipCodec)
        return inspectPluginPackage(zip.names, supportedApi = PLUGIN_API_VERSION) { name, consume ->
            zip.read(name, consume)
        }
    }

    fun mergedRecords(): List<PluginRecord> = store.records.value.map(decisions::applyDecision)

    fun readPackageAvatar(record: PluginRecord, path: String): ImageBitmap? {
        if (path.isBlank() || !isSafePluginPath(path)) return null
        val cacheKey = "${record.id}:${record.versionCode}:$path"
        synchronized(avatarCache) {
            if (avatarCache.containsKey(cacheKey)) return avatarCache[cacheKey]
        }
        val decoded = runCatching {
            val archiveBytes = store.bytes(record)
            val zip = BoundedZip(archiveBytes, MAX_PACKAGE_ENTRIES, MAX_PACKAGE_BYTES, JvmZipCodec)
            if (path !in zip.names) return@runCatching null
            val out = ByteArrayOutputStream()
            zip.read(path) { chunk, count ->
                require(out.size() + count <= MAX_AVATAR_BYTES)
                out.write(chunk, 0, count)
            }
            decodeDesktopPluginAvatar(out.toByteArray())
        }.getOrNull()
        synchronized(avatarCache) {
            avatarCache[cacheKey] = decoded
        }
        return decoded
    }

    fun clearAvatarCache() {
        synchronized(avatarCache) {
            avatarCache.clear()
        }
    }
}

/**
 * Desktop plugin host implementing [DocumentPluginHost].
 *
 * Desktop supports browsing, subscribing, inspecting, and installing `web`, `web-ui`, and
 * `declarative` packages (opening `web` plugins in the system browser), while clearly reporting
 * that `dex` and `js-v1` code runtimes require mobile hosts.
 */
internal class DesktopPluginHost(
    private val onNavigate: (AppRoute) -> Unit,
    private val onOpenUrl: (String) -> Unit,
) : DocumentPluginHost() {

    private var recordsState by mutableStateOf(DesktopPluginBackend.mergedRecords())

    override val records: List<PluginRecord>
        get() = recordsState

    override val brokenIds: Set<String> = emptySet()

    override val work: CoroutineScope
        get() = DesktopPluginBackend.work

    override val hostVersion: Int
        get() = DESKTOP_HOST_VERSION

    override val subscriptionStore: PluginSubscriptionStore
        get() = DesktopPluginBackend.subscriptions

    override val hostEnvironment: PluginHostEnvironment = desktopPluginEnvironment

    override val jsRuntime: PluginJsRuntime? = null

    fun syncRecords() {
        recordsState = DesktopPluginBackend.mergedRecords()
    }

    override fun supportedCapabilityIds(): Set<String> = hostEnvironment.supportedCapabilities

    override fun supportsHomeEntry(manifest: PluginManifest): Boolean = manifest.isWeb

    override fun cached(url: String): MarketIndex? = DesktopPluginBackend.catalogClient.catalog.cached(url)

    override suspend fun load(force: Boolean): PluginCatalog.Loaded =
        withContext(Dispatchers.IO) {
            DesktopPluginBackend.catalogClient.catalog.load(PluginCatalogSettings.url, force)
        }

    override fun formatCount(value: Long): String = when {
        value >= 1_000_000L -> "${formatFixed(value / 1_000_000.0, 1)}M"
        value >= 1_000L -> "${formatFixed(value / 1_000.0, 1)}k"
        else -> value.toString()
    }

    override fun formatDate(value: Long): String {
        val dt = campusDateTimeOf(value)
        return "${dt.year}-${formatTwoDigits(dt.month.ordinal + 1)}-${formatTwoDigits(dt.day)}"
    }

    override fun avatar(record: PluginRecord, path: String): ImageBitmap? =
        DesktopPluginBackend.readPackageAvatar(record, path)

    override suspend fun installedSize(record: PluginRecord): Long? = withContext(Dispatchers.IO) {
        DesktopPluginBackend.files.sizeOf("${record.id}-${record.versionCode}.zip")
    }

    override fun clearTemporaryPackages(): Int {
        DesktopPluginBackend.clearAvatarCache()
        return DesktopPluginBackend.files.clearTemporaryFiles()
    }

    override fun open(route: AppRoute) {
        onNavigate(route)
    }

    override fun unsupportedReason(entry: MarketEntry): String? {
        val selection = MarketArtifactSelector.select(entry, hostEnvironment)
        if (selection is ArtifactSelectionResult.Selected) return null
        val type = entry.type.lowercase()
        return when {
            selection is ArtifactSelectionResult.Incompatible && selection.reasonCode == "missing_capability" ->
                selection.message
            type == "dex" || type == "js" || type == "js-v1" ->
                DesktopStrings.current.pluginDesktopMobileRuntimeRequired
            selection is ArtifactSelectionResult.Incompatible -> selection.message
            else -> DesktopStrings.current.pluginDesktopRuntimeUnsupported(entry.type)
        }
    }

    override suspend fun pickPackage(): ByteArray? = withContext(Dispatchers.IO) {
        val picked = DesktopFileDialogs.pickFiles(
            title = DesktopStrings.current.pluginPickZipTitle,
            multi = false,
            extensions = listOf("zip"),
        ).firstOrNull() ?: return@withContext null
        require(picked.length() <= MAX_PLUGIN_DOWNLOAD_BYTES) {
            CoreStrings.current.pluginReadFailed
        }
        picked.readBytes()
    }

    private class DesktopOverlaidReview(
        val raw: PluginArchiveStore.Review,
        override val previousRecord: PluginRecord?,
    ) : PluginInstallReview {
        override val manifest: PluginManifest get() = raw.manifest
    }

    private fun overlayReview(review: PluginArchiveStore.Review): PluginInstallReview =
        DesktopOverlaidReview(review, review.previousRecord?.let(DesktopPluginBackend.decisions::applyDecision))

    private fun unwrapReview(pending: PluginInstallReview): PluginArchiveStore.Review =
        (pending as? DesktopOverlaidReview)?.raw ?: requireNotNull(pending as? PluginArchiveStore.Review)

    override suspend fun inspectLocal(bytes: ByteArray): PluginInstallReview =
        withContext(Dispatchers.IO) {
            overlayReview(DesktopPluginBackend.store.prepare(bytes))
        }

    override suspend fun inspectMarket(entry: MarketEntry): PluginInstallReview =
        inspectMarketForEnv(entry)

    override suspend fun inspectMarketForEnv(entry: MarketEntry): PluginInstallReview =
        inspectMarketForEnv(entry, usesPlaceholderId = false)

    override suspend fun inspectMarketForEnv(entry: MarketEntry, usesPlaceholderId: Boolean): PluginInstallReview =
        withContext(Dispatchers.IO) {
            when (val selection = MarketArtifactSelector.select(entry, hostEnvironment)) {
                is ArtifactSelectionResult.Incompatible -> {
                    val reason = unsupportedReason(entry) ?: selection.message
                    throw IllegalArgumentException(reason)
                }
                is ArtifactSelectionResult.Selected -> {
                    val artifact = selection.artifact
                    val normalizedType = if (artifact.runtime == "js-v1") "js" else artifact.runtime
                    val effectiveEntry = entry.copy(
                        isWeb = normalizedType == "web",
                        isWebUi = normalizedType == "web-ui",
                        rawType = normalizedType,
                        download = artifact.download,
                        mirrors = artifact.mirrors,
                        sha256 = artifact.sha256,
                        size = artifact.size,
                        minAppVersionCode = artifact.minHostVersionCode,
                        requiredCapabilities = artifact.requiredCapabilities,
                        optionalCapabilities = artifact.optionalCapabilities,
                    )
                    val bytes = DesktopPluginBackend.catalogClient.download(effectiveEntry)
                    overlayReview(DesktopPluginBackend.store.prepare(bytes, effectiveEntry, usesPlaceholderId))
                }
            }
        }

    override suspend fun commit(pending: PluginInstallReview) {
        commitWithCapabilities(pending, emptyList(), emptyList(), "")
    }

    override suspend fun commitWithCapabilities(
        pending: PluginInstallReview,
        granted: List<String>,
        denied: List<String>,
        updateSource: String,
    ) {
        val review = unwrapReview(pending)
        withContext(Dispatchers.IO) {
            DesktopPluginBackend.decisions.commit(DesktopPluginBackend.store, review, granted, denied, updateSource)
        }
        syncRecords()
    }

    override fun cancel(pending: PluginInstallReview) = Unit

    override suspend fun refresh() {
        withContext(Dispatchers.IO) {
            DesktopPluginBackend.store.refresh()
        }
        syncRecords()
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.IO) {
            DesktopPluginBackend.store.setEnabled(id, enabled)
        }
        syncRecords()
    }

    override suspend fun setVpnEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.IO) {
            DesktopPluginBackend.store.update(id) { record ->
                if (record.webVpnLocked()) record else record.copy(vpnOverride = enabled)
            }
        }
        syncRecords()
    }

    override suspend fun uninstall(id: String) {
        val bindingWarning = withContext(Dispatchers.IO) {
            DesktopPluginBackend.decisions.uninstall(DesktopPluginBackend.store, id) { pluginId, source ->
                subscriptionStore.bindPluginSource(pluginId, source)
            }
        }
        DesktopPluginBackend.clearAvatarCache()
        syncRecords()
        if (bindingWarning != null) {
            System.getLogger(DesktopPluginHost::class.java.name).log(
                System.Logger.Level.WARNING, "Plugin $id uninstalled but its update source could not be reset", bindingWarning,
            )
        }
    }

    fun openExternal(url: String) {
        onOpenUrl(url)
    }
}

internal fun AppRoute.isDesktopPluginRoute(): Boolean =
    this == AppRoute.Plugins ||
        this is AppRoute.PluginDetail ||
        this is AppRoute.PluginTools ||
        this is AppRoute.PluginWeb ||
        this is AppRoute.Plugin

/**
 * Entry composable for all five plugin routes on Desktop (`Plugins`, `PluginDetail`,
 * `PluginTools`, `PluginWeb`, `Plugin`).
 */
@Composable
internal fun DesktopPluginsPage(
    route: AppRoute,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val currentOnNavigate by rememberUpdatedState(onNavigate)
    val currentOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val host = remember {
        DesktopPluginHost(
            onNavigate = { currentOnNavigate(it) },
            onOpenUrl = { currentOnOpenUrl(it) },
        )
    }
    LaunchedEffect(host) {
        DesktopPluginBackend.store.records.collect {
            host.syncRecords()
        }
    }

    when (route) {
        AppRoute.Plugins -> MobilePluginManagement(
            route = route,
            host = host,
            onBack = onBack,
            navigate = { detail -> onNavigate(detail) },
        )

        is AppRoute.PluginDetail -> MobilePluginManagement(
            route = route,
            host = host,
            onBack = { onNavigate(AppRoute.Plugins) },
            navigate = { detail -> onNavigate(detail) },
        )

        is AppRoute.PluginTools -> MobilePluginManagement(
            route = route,
            host = host,
            onBack = { onNavigate(AppRoute.PluginDetail(route.pluginId)) },
            navigate = { detail -> onNavigate(detail) },
        )

        is AppRoute.PluginWeb -> DesktopPluginWebScreen(
            pluginId = route.pluginId,
            host = host,
            onBack = { onNavigate(AppRoute.PluginDetail(route.pluginId)) },
        )

        is AppRoute.Plugin -> {
            val runtime = host.jsRuntime
            val record = host.records.firstOrNull { it.id == route.pluginId }
            val title = record?.manifest?.pageTitle(route.page)
                ?: record?.manifest?.name
                ?: DesktopStrings.current.routePlugins
            if (runtime != null && record?.manifest?.isJs == true) {
                PluginJsPageScreen(
                    title = title,
                    runtime = runtime,
                    pluginId = route.pluginId,
                    pageId = route.page,
                    onBack = { onNavigate(AppRoute.PluginDetail(route.pluginId)) },
                )
            } else {
                PluginWebStatusPage(
                    title = title,
                    error = "${DesktopStrings.current.pluginDesktopPageUnavailableTitle}\n${DesktopStrings.current.pluginDesktopPageUnavailableBody}",
                    onBack = { onNavigate(AppRoute.PluginDetail(route.pluginId)) },
                )
            }
        }

        else -> Unit
    }
}

@Composable
private fun DesktopPluginWebScreen(
    pluginId: String,
    host: DesktopPluginHost,
    onBack: () -> Unit,
) {
    val strings = DesktopStrings.current
    var title by remember(pluginId) { mutableStateOf(strings.routePlugins) }
    var targetUrl by remember(pluginId) { mutableStateOf<String?>(null) }
    var error by remember(pluginId) { mutableStateOf<String?>(null) }
    var autoOpened by remember(pluginId) { mutableStateOf(false) }

    LaunchedEffect(pluginId) {
        error = null
        targetUrl = null
        try {
            val session = withContext(Dispatchers.IO) {
                DesktopPluginBackend.store.openWeb(pluginId)
            }
            val record = session.record
            title = record.manifest.name.ifBlank { strings.routePlugins }
            val target = record.webTarget(WebVpnUtil.GATEWAY_ORIGIN, WebVpnUtil::getVpnUrl)
            val safeUrl = desktopBrowserTarget(target.url)?.takeIf {
                it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true)
            }
            if (safeUrl == null) {
                error = strings.pluginDesktopWebInvalidUrl
            } else {
                targetUrl = safeUrl
                if (!autoOpened) {
                    autoOpened = true
                    host.openExternal(safeUrl)
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (e: Exception) {
            error = e.message?.takeIf { it.isNotBlank() } ?: strings.pluginDesktopWebFailed
        }
    }

    val resolvedUrl = targetUrl
    if (resolvedUrl == null || error != null) {
        PluginWebStatusPage(title = title, error = error, onBack = onBack)
    } else {
        val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
        PageScaffold(
            title = title,
            onBack = onBack,
            scrollBehavior = scrollBehavior,
        ) { page ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(page.toPaddingValues())
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = strings.pluginDesktopWebOpened,
                    style = DzhzTheme.type.body,
                    color = DzhzTheme.colors.ink,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = resolvedUrl,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
                Spacer(Modifier.height(16.dp))
                PillButton(
                    text = strings.pluginDesktopOpenInBrowser,
                    onClick = { host.openExternal(resolvedUrl) },
                    primary = true,
                )
            }
        }
    }
}
