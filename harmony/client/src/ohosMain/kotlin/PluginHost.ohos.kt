package com.xjtu.toolbox.harmony

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.SystemZipCodec
import com.xjtu.toolbox.platform.decodeImage
import com.xjtu.toolbox.platform.decodeImageSize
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
private fun unsupported(type: String): String? = when (type) {
    "web" -> null
    "dex" -> "此版本需要 Android DEX 运行环境"
    else -> "当前平台不支持网页脚本扩展"
}

private val store by lazy {
    PluginArchiveStore(PrivatePluginFiles, PHONE_CODE, { archive(it).inspected }) { manifest ->
        unsupported(manifest.type) ?: if (manifest.webCasSites.isNotEmpty()) "当前平台不支持插件独立认证" else null
    }
}
private val market by lazy {
    KtorPluginCatalog(campusPublicClient.engine,
        { PrivatePluginFiles.read("catalog.json", MAX_PACKAGE_BYTES.toInt())?.decodeToString() },
        { PrivatePluginFiles.replace("catalog.json", it.encodeToByteArray()) })
}
private val pluginWork = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

internal class OhosPluginHost(private val navigate: (AppRoute) -> Unit) : DocumentPluginHost() {
    override val work get() = pluginWork
    override val hostVersion get() = PHONE_CODE
    override var records by mutableStateOf(emptyList<PluginRecord>())
        private set
    override var brokenIds by mutableStateOf(emptySet<String>())
        private set
    private val avatars = mutableStateMapOf<PluginRecord, ImageBitmap>()
    private val refreshLock = kotlinx.coroutines.sync.Mutex()

    override fun cached(url: String) = market.catalog.cached(url)
    override suspend fun load(force: Boolean) = withContext(Dispatchers.Default) {
        market.catalog.load(PluginCatalogSettings.url, force)
    }
    override fun unsupportedReason(entry: MarketEntry) = unsupported(entry.type)
    override fun open(route: AppRoute) = navigate(route)
    override fun formatCount(value: Long) = value.toString().reversed().chunked(3).joinToString(",").reversed()
    override fun formatDate(value: Long) = Instant.fromEpochMilliseconds(value)
        .toLocalDateTime(TimeZone.currentSystemDefault()).toString().replace('T', ' ').take(16)
    override fun avatar(record: PluginRecord, path: String) = avatars[record]
    override suspend fun installedSize(record: PluginRecord) = withContext(Dispatchers.Default) {
        runCatching { store.bytes(record).size.toLong() }.getOrNull()
    }

    // Import staging is deleted in pickArchiveBytes and downloads stay in memory.
    override fun clearTemporaryPackages() = clearAbandonedImports()
    override suspend fun pickPackage() = pickArchiveBytes(MAX_PLUGIN_DOWNLOAD_BYTES.toInt())
    override suspend fun inspectLocal(bytes: ByteArray) = withContext(Dispatchers.Default) { store.prepare(bytes) }
    override suspend fun inspectMarket(entry: MarketEntry) = withContext(Dispatchers.Default) {
        store.prepare(market.download(entry), entry)
    }
    override suspend fun commit(pending: PluginInstallReview) = withContext(Dispatchers.Default) {
        store.commit(pending as PluginArchiveStore.Review)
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
            avatars.clear()
            avatars.putAll(images)
            brokenIds = bad
            records = list
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { showBriefMessage("无法读取插件清单") }
    }

    override suspend fun setEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.Default) { store.update(id) { it.copy(enabled = enabled) } }
        refresh()
    }
    override suspend fun setVpnEnabled(id: String, enabled: Boolean) {
        withContext(Dispatchers.Default) { store.update(id) { if (it.webVpnLocked()) it else it.copy(vpnOverride = enabled) } }
        refresh()
    }
    override suspend fun uninstall(id: String) {
        withContext(Dispatchers.Default) { store.update(id) { null } }
        refresh()
    }

}

internal suspend fun webRecord(id: String): PluginRecord = withContext(Dispatchers.Default) {
    store.refresh()
    val item = requireNotNull(store.records.value.firstOrNull { it.id == id }) { "插件不存在" }
    check(item.enabled) { "插件已停用，请先启用" }
    store.verifyInstalled(item)
    item
}
