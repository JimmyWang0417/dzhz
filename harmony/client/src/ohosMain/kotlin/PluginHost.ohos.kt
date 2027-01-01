package com.xjtu.toolbox.harmony

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.SystemZipCodec
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlin.time.Instant

private fun archive(bytes: ByteArray) = PluginArchive(bytes, SystemZipCodec, supportedApi = 0)

// 当前仅有网页和网页界面扩展，并没有向二者暴露 v3 的宿主能力桥。
private val pluginEnvironment = PluginHostEnvironment(
    platform = "harmonyos",
    supportedRuntimes = setOf("web", "web-ui"),
    hostVersionCode = PHONE_CODE,
    supportedCapabilities = emptySet(),
    jsEnabledByChannel = false,
)

private fun unsupportedManifest(manifest: PluginManifest): String? {
    if (manifest.type == "dex") return "此版本需要 Android DEX 运行环境"
    if (manifest.type !in pluginEnvironment.supportedRuntimes) return "当前平台不支持该插件类型"
    val missing = pluginEnvironment.missingCapabilities(manifest.type, manifest.requiredCapabilities)
    return if (missing.isEmpty()) null else "当前平台不支持插件必需的能力：${missing.joinToString("、")}"
}

private val store by lazy {
    PluginArchiveStore(PrivatePluginFiles, PHONE_CODE, { archive(it).inspected }, ::unsupportedManifest)
}
private val market by lazy {
    KtorPluginCatalog(campusPublicClient.engine,
        { PrivatePluginFiles.read("catalog.json", MAX_PACKAGE_BYTES.toInt())?.decodeToString() },
        { PrivatePluginFiles.replace("catalog.json", it.encodeToByteArray()) })
}
private val pluginWork = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

internal val pluginBindings = PluginHostBindings(
    read = PrivatePluginFiles::read,
    replace = PrivatePluginFiles::replace,
    remove = PrivatePluginFiles::remove,
    reminder = { id, next, completed, dismiss ->
        Host.post("pluginReminderSync", id.toString(), buildJsonObject {
            if (dismiss) put("dismiss", true)
            next?.let { put("next", it.payload()) }
            completed?.let { put("completed", it.payload()) }
        }.toString())
    },
)

private fun PluginHostReminder.payload() = buildJsonObject {
    put("deadlineMs", deadlineMs)
    put("title", title)
    put("text", text)
}

internal class OhosPluginHost(
    private val navigate: (AppRoute) -> Unit,
    private val onSitesInvalidated: suspend (String) -> Unit = {},
) : DocumentPluginHost() {
    override fun supportsHomeEntry(manifest: PluginManifest) = !manifest.isWebUi && unsupportedManifest(manifest) == null

    override val work get() = pluginWork
    override val hostVersion get() = PHONE_CODE
    override var records by mutableStateOf(emptyList<PluginRecord>())
        private set
    override var brokenIds by mutableStateOf(emptySet<String>())
        private set
    private val avatars = mutableStateMapOf<PluginRecord, ImageBitmap>()
    private val refreshLock = kotlinx.coroutines.sync.Mutex()

    // An older test build may have left reminders for an adapter no longer available.
    fun reconcileInactive() {
        try {
            PluginQuietRequests.retainOwners(pluginBindings.activeIds)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            showBriefMessage("无法清理停用插件的静默状态")
        } finally {
            Host.post("pluginReminderPrune", pluginBindings.activeSlots.joinToString(","))
        }
    }

    internal suspend fun readSportsRunUi(): VerifiedWebUiScript? = withContext(Dispatchers.Default) {
        store.readVerifiedWebUi(WEB_UI_SPORTS_RUN) { bytes, path ->
            val buf = Buffer()
            archive(bytes).copyVerified(path) { data, n -> buf.write(data, 0, n) }
            buf.readByteArray()
        }
    }

    override fun cached(url: String) = market.catalog.cached(url)
    override suspend fun load(force: Boolean) = withContext(Dispatchers.Default) {
        market.catalog.load(PluginCatalogSettings.url, force)
    }
    override val hostEnvironment: PluginHostEnvironment get() = pluginEnvironment
    override fun open(route: AppRoute) = navigate(route)
    override fun formatCount(value: Long) = value.toString().reversed().chunked(3).joinToString(",").reversed()
    override fun formatDate(value: Long) = Instant.fromEpochMilliseconds(value)
        .toLocalDateTime(TimeZone.currentSystemDefault()).toString().replace('T', ' ').take(16)
    override fun avatar(record: PluginRecord, path: String) = avatars[record]
    override suspend fun installedSize(record: PluginRecord) = withContext(Dispatchers.Default) {
        attemptUnlessCancelled { store.bytes(record).size.toLong() }.getOrNull()
    }

    // Import staging is deleted in pickArchiveBytes and downloads stay in memory.
    override fun clearTemporaryPackages() = clearAbandonedImports()
    override suspend fun pickPackage() = pickArchiveBytes(MAX_PLUGIN_DOWNLOAD_BYTES.toInt())
    override suspend fun inspectLocal(bytes: ByteArray) = withContext(Dispatchers.Default) { store.prepare(bytes) }
    override suspend fun inspectMarket(entry: MarketEntry): PluginInstallReview = inspectMarketForEnv(entry)
    override suspend fun inspectMarketForEnv(entry: MarketEntry): PluginInstallReview =
        inspectMarketForEnv(entry, usesPlaceholderId = false)

    override suspend fun inspectMarketForEnv(entry: MarketEntry, usesPlaceholderId: Boolean): PluginInstallReview =
        withContext(Dispatchers.Default) {
            val artifact = when (val selection = MarketArtifactSelector.select(entry, pluginEnvironment)) {
                is ArtifactSelectionResult.Incompatible -> throw IllegalArgumentException(selection.message)
                is ArtifactSelectionResult.Selected -> selection.artifact
            }
            val selected = entry.copy(
                isWeb = artifact.runtime == "web",
                isWebUi = artifact.runtime == "web-ui",
                rawType = artifact.runtime,
                download = artifact.download,
                mirrors = artifact.mirrors,
                sha256 = artifact.sha256,
                size = artifact.size,
                minAppVersionCode = artifact.minHostVersionCode,
                requiredCapabilities = artifact.requiredCapabilities,
                optionalCapabilities = artifact.optionalCapabilities,
            )
            store.prepare(market.download(selected), selected, usesPlaceholderId)
        }

    override suspend fun commitWithCapabilities(
        pending: PluginInstallReview,
        granted: List<String>,
        denied: List<String>,
        updateSource: String,
    ) {
        require(granted.isEmpty()) { "当前平台无法授予插件宿主能力" }
        commit(pending)
    }

    override suspend fun commit(pending: PluginInstallReview) {
        val review = pending as PluginArchiveStore.Review
        withContext(Dispatchers.Default) { store.commit(review) }
        attemptUnlessCancelled { onSitesInvalidated(review.manifest.id) }
    }

    override fun cancel(pending: PluginInstallReview) {
        (pending as PluginArchiveStore.Review).archive.fill(0)
    }

    override suspend fun refresh() = refreshLock.withLock {
        try {
            val bad = mutableSetOf<String>()
            val images = mutableMapOf<PluginRecord, ImageBitmap>()
            val list = withContext(Dispatchers.Default) {
                store.refresh()
                store.records.value.also { items ->
                    for (item in items) {
                        ensureActive()
                        try {
                            val checked = archive(store.bytes(item))
                            check(checked.inspected.runtime == item.manifest && checked.inspected.signerSha256 == item.signerSha256)
                            val path = item.manifest.authorAvatar
                            if (path.isNotEmpty() && path in checked.inspected.files) {
                                val buffer = Buffer()
                                checked.copyVerified(path) { data, n -> buffer.write(data, 0, n) }
                                val bytes = buffer.readByteArray()
                                decodeImageSize(bytes)?.let { decodeImage(bytes, it, 256) }?.let { images[item] = it }
                            }
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { bad += item.id }
                    }
                }
            }
            for (record in list) {
                if (record.manifest.type == "dex" && unsupportedManifest(record.manifest) != null) {
                    try { pluginBindings.retire(record.id, uninstall = false) }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { showBriefMessage("无法清理停用插件的提醒状态") }
                }
            }
            // The last uninstall may have removed its row before the OS accepted cancellation.
            reconcileInactive()
            avatars.clear()
            avatars.putAll(images)
            brokenIds = bad
            records = list
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { showBriefMessage("无法读取插件清单") }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.Default) { store.setEnabled(id, enabled) }
        if (!enabled) {
            try {
                attemptUnlessCancelled { onSitesInvalidated(id) }
            } finally {
                try {
                    pluginBindings.retire(id, uninstall = false)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    showBriefMessage("无法清理停用插件的提醒状态")
                }
            }
        }
        refresh()
    }

    override suspend fun setVpnEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.Default) { store.update(id) { if (it.webVpnLocked()) it else it.copy(vpnOverride = enabled) } }
        refresh()
    }

    override suspend fun uninstall(id: String) {
        withContext(NonCancellable) {
            val previous = store.records.value.firstOrNull { it.id == id }
            withContext(Dispatchers.Default) { store.update(id) { null } }
            try {
                attemptUnlessCancelled { onSitesInvalidated(id) }
            } finally {
                if (previous?.manifest?.type == "dex") {
                    try { pluginBindings.retire(id, uninstall = true) }
                    finally { reconcileInactive() }
                }
            }
        }
        refresh()
    }
}

internal suspend fun webRecord(id: String) = withContext(Dispatchers.Default) { store.openWeb(id) }
