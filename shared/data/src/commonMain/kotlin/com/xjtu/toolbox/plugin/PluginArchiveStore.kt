// l10n-ignore-file
package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.toHex
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlin.time.Clock

/** 存储按单值原子替换；文件名绝不取自 ZIP 条目。 */
interface PluginFiles {
    /** Return null only for a missing entry. Read errors and size violations must throw. */
    fun read(key: String, limit: Int): ByteArray?
    fun replace(key: String, bytes: ByteArray)
    fun remove(key: String)
    fun names(): List<String>
}

class PluginArchiveStore(
    private val files: PluginFiles,
    private val hostVersion: Int,
    private val inspect: (ByteArray) -> InspectedPackage,
    private val unsupported: (PluginManifest) -> String?,
) {
    private val lock = Mutex()
    private val published = MutableStateFlow<List<PluginRecord>>(emptyList())
    private val webGuard = Any()
    private val revision = MutableStateFlow(0L)
    val records = published.asStateFlow()
    private var loaded = false
    private val registry = "registry.json"
    private val archiveName = Regex("[a-z][a-z0-9_.]{1,31}-[0-9]+[.]zip")
    private fun PluginRecord.key() = "$id-$versionCode.zip".also { require(archiveName.matches(it)) }

    // 归档存储始终显式写入 enabled 字段，避免 AppJson 将缺失/null 回填为默认值 true。
    // 此处仅读取标记位，不额外反序列化第二份清单也不改变其他宿主的编解码。
    @Serializable
    private class RegistryFlags(val plugins: List<Flag>) {
        @Serializable
        class Flag(val enabled: JsonPrimitive)
    }

    private fun decodeRegistry(bytes: ByteArray): List<PluginRecord> {
        val text = bytes.decodeToString(throwOnInvalidSequence = true)
        val flags = AppJson.decodeFromString(RegistryFlags.serializer(), text).plugins
        val records = AppJson.decodeFromString(PluginRegistryFile.serializer(), text).plugins
        check(flags.size == records.size && records.indices.all { i ->
            flags[i].enabled == JsonPrimitive(records[i].enabled)
        }) { "插件启用状态损坏" }
        return records
    }

    private fun load() {
        if (loaded) return
        val bytes = files.read(registry, REGISTRY_LIMIT)
        val list = if (bytes == null) {
            // An unreadable registry must never turn every installed archive into an orphan.
            check(registry !in files.names()) { "无法读取插件注册表" }
            emptyList()
        } else decodeRegistry(bytes)
        check(list.distinctBy { it.id }.size == list.size)
        for (record in list) {
            record.key()
            check(record.id == record.manifest.id && record.versionCode == record.manifest.versionCode &&
                HEX_SHA256_PATTERN.matches(record.signerSha256))
        }
        // Keep packages from an older or more capable host available for updates and removal.
        published.value = list.map { record ->
            if (record.enabled && unsupported(record.manifest) != null) record.copy(enabled = false) else record
        }
        loaded = true
    }

    suspend fun refresh() = lock.withLock {
        load()
        // 若在归档与注册表替换之间中断，以注册表为准。
        val keep = published.value.map { it.key() }.toSet()
        files.names().filter { archiveName.matches(it) && it !in keep }.forEach { runCatching { files.remove(it) } }
    }

    private fun save(next: List<PluginRecord>) {
        val bytes = AppJson.encodeToString(PluginRegistryFile.serializer(), PluginRegistryFile(next)).encodeToByteArray()
        require(bytes.size <= REGISTRY_LIMIT)
        files.replace(registry, bytes)
        synchronizedBlock(webGuard) {
            published.value = next
            // 快速禁用再启用可能在订阅者恢复前产生相同列表。
            revision.value++
        }
    }

    class Review(
        val archive: ByteArray,
        val signed: InspectedPackage,
        override val previousRecord: PluginRecord?,
    ) : PluginInstallReview {
        override val manifest get() = signed.runtime
    }

    suspend fun prepare(
        bytes: ByteArray,
        source: MarketEntry? = null,
        usesPlaceholderId: Boolean = false,
    ): Review {
        val signed = inspect(bytes)
        val manifest = signed.runtime
        if (source != null) {
            val idMatches = source.id == manifest.id || usesPlaceholderId
            require(
                idMatches && source.type == manifest.type &&
                    (source.versionCode == 0 || source.versionCode == manifest.versionCode),
            ) { "安装包与市场条目不一致" }
        }
        requireSupported(manifest)
        return lock.withLock {
            load()
            val existing = published.value.find { it.id == manifest.id }
            manifest.requireInstallable(hostVersion, signed.signerSha256, existing)
            Review(bytes, signed, existing)
        }
    }

    suspend fun commit(review: Review) = lock.withLock {
        load()
        val before = published.value
        review.requireCurrent(before)
        val checked = inspect(review.archive)
        require(checked.manifest == review.signed.manifest && checked.signerSha256 == review.signed.signerSha256)
        requireSupported(checked.runtime)
        checked.runtime.requireInstallable(hostVersion, checked.signerSha256, review.previousRecord)
        val record = review.installRecord(checked.signerSha256, Clock.System.now().toEpochMilliseconds())
        currentCoroutineContext().ensureActive()
        files.replace(record.key(), review.archive)
        try {
            currentCoroutineContext().ensureActive()
            save(before.filterNot { it.id == record.id } + record)
        } catch (failure: Throwable) {
            runCatching { files.remove(record.key()) }
            throw failure
        }
        review.previousRecord?.let { runCatching { files.remove(it.key()) } }
        Unit
    }

    suspend fun update(id: String, change: (PluginRecord) -> PluginRecord?) = lock.withLock {
        load()
        val old = published.value.single { it.id == id }
        val next = change(old)
        require(next == null || next == old.copy(enabled = next.enabled, vpnOverride = next.vpnOverride))
        if (next?.enabled == true && !old.enabled) requireSupported(old.manifest)
        save(published.value.mapNotNull { if (it.id == id) next else it })
        if (next == null) runCatching { files.remove(old.key()) }
        Unit
    }

    suspend fun setEnabled(id: String, enabled: Boolean) = lock.withLock {
        load()
        val record = checkNotNull(published.value.singleOrNull { it.id == id }) { "插件不存在" }
        if (enabled) requireSupported(record.manifest)
        save(published.value.withPluginEnabled(id, enabled))
    }

    private fun requireSupported(manifest: PluginManifest) {
        unsupported(manifest)?.let { throw IllegalArgumentException(it) }
    }

    suspend fun setToolsEnabled(id: String, enabled: Boolean) = lock.withLock {
        load()
        check(published.value.any { it.id == id }) { "插件不存在" }
        save(published.value.map { if (it.id == id) it.copy(toolsEnabled = enabled) else it })
    }

    suspend fun setToolEnabled(id: String, tool: String, enabled: Boolean) = lock.withLock {
        load()
        check(published.value.any { it.id == id }) { "插件不存在" }
        save(published.value.map { record ->
            if (record.id != id) record
            else {
                val nextDisabled = if (enabled) {
                    record.disabledTools.filterNot { it == tool }
                } else {
                    (record.disabledTools + tool).distinct()
                }
                record.copy(disabledTools = nextDisabled)
            }
        })
    }

    suspend fun readVerifiedWebUi(
        target: String,
        readFile: (ByteArray, String) -> ByteArray,
    ): VerifiedWebUiScript? = lock.withLock {
        try {
            load()
            val record = published.value.singleOrNull {
                it.enabled && it.manifest.isWebUi && it.manifest.webUiTarget == target
            } ?: return@withLock null
            val declared = validWebUiScript(record) ?: return@withLock null
            val source = loadVerifiedWebUiSource(record, declared, readFile) ?: return@withLock null
            VerifiedWebUiScript(id = record.id, target = target, source = source)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    private fun validWebUiScript(record: PluginRecord): PluginFileEntry? {
        if (!HEX_SHA256_PATTERN.matches(record.signerSha256)) return null
        val declared = record.manifest.webUiScript ?: return null
        if (!isSafePluginPath(declared.path) || !declared.path.endsWith(".js")) return null
        if (declared.size !in 1..MAX_WEB_UI_SCRIPT_BYTES) return null
        if (!HEX_SHA256_PATTERN.matches(declared.sha256)) return null
        return declared
    }

    private fun loadVerifiedWebUiSource(
        record: PluginRecord,
        declared: PluginFileEntry,
        readFile: (ByteArray, String) -> ByteArray,
    ): String? {
        val archiveBytes = bytes(record)
        val checked = inspect(archiveBytes)
        if (checked.runtime != record.manifest || checked.signerSha256 != record.signerSha256) return null
        if (unsupported(checked.runtime) != null) return null
        if (checked.runtime.hostVersionError(hostVersion) != null) return null

        val scriptBytes = readFile(archiveBytes, declared.path)
        if (scriptBytes.size.toLong() != declared.size) return null
        if (casSha256(scriptBytes).toHex() != declared.sha256) return null
        return scriptBytes.decodeToString(throwOnInvalidSequence = true)
    }

    fun bytes(record: PluginRecord): ByteArray = checkNotNull(files.read(record.key(), MAX_PLUGIN_DOWNLOAD_BYTES.toInt()))

    fun verifyInstalled(record: PluginRecord): InspectedPackage {
        val checked = inspect(bytes(record))
        check(checked.runtime == record.manifest && checked.signerSha256 == record.signerSha256)
        unsupported(checked.runtime)?.let { error(it) }
        return checked
    }

    /** 无关编辑会保留原记录实例；重新启用旧安装记录不会复活已销毁页面。 */
    inner class WebSession(val record: PluginRecord) {
        fun current() = published.value.any { it === record }

        fun enqueue(start: () -> Unit) = synchronizedBlock(webGuard) {
            if (current()) start()
        }

        suspend fun awaitRemoval() {
            revision.first { !current() }
        }
    }

    suspend fun openWeb(id: String): WebSession {
        refresh()
        val record = requireNotNull(published.value.singleOrNull { it.id == id }) { "插件不存在" }
        check(record.enabled) { "插件已停用，请先启用" }
        check(record.manifest.isWeb) { "这个插件没有声明网页地址" }
        verifyInstalled(record)
        currentCoroutineContext().ensureActive()
        return WebSession(record).also { check(it.current()) { "插件已变更，请重新打开" } }
    }

    private companion object { const val REGISTRY_LIMIT = 16 * 1024 * 1024 }
}
