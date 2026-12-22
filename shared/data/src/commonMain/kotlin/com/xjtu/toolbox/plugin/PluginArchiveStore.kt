package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.platform.synchronizedBlock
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

/** Storage replaces a single value atomically. File names never come from ZIP entries. */
internal interface PluginFiles {
    fun read(key: String, limit: Int): ByteArray?
    fun replace(key: String, bytes: ByteArray)
    fun remove(key: String)
    fun names(): List<String>
}

internal class PluginArchiveStore(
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

    // The archive store has always written enabled explicitly. AppJson otherwise turns
    // missing/null flags into PluginRecord's default true. Read just the flags without
    // materializing a second copy of the manifests or changing other hosts' codecs.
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
        val list = if (bytes == null) emptyList() else decodeRegistry(bytes)
        check(list.distinctBy { it.id }.size == list.size)
        for (record in list) {
            record.key()
            check(record.id == record.manifest.id && record.versionCode == record.manifest.versionCode &&
                HEX_SHA256_PATTERN.matches(record.signerSha256))
        }
        published.value = list
        loaded = true
    }

    suspend fun refresh() = lock.withLock {
        load()
        // If interrupted between the archive and registry replacements, the registry wins.
        val keep = published.value.map { it.key() }.toSet()
        files.names().filter { archiveName.matches(it) && it !in keep }.forEach { runCatching { files.remove(it) } }
    }

    private fun save(next: List<PluginRecord>) {
        val bytes = AppJson.encodeToString(PluginRegistryFile.serializer(), PluginRegistryFile(next)).encodeToByteArray()
        require(bytes.size <= REGISTRY_LIMIT)
        files.replace(registry, bytes)
        synchronizedBlock(webGuard) {
            published.value = next
            // A rapid disable/enable can end with an equal list before a collector resumes.
            revision.value++
        }
    }

    internal class Review(
        val archive: ByteArray,
        val signed: InspectedPackage,
        override val previousRecord: PluginRecord?,
    ) : PluginInstallReview {
        override val manifest get() = signed.runtime
    }

    suspend fun prepare(bytes: ByteArray, source: MarketEntry? = null): Review {
        val signed = inspect(bytes)
        val manifest = signed.runtime
        if (source != null) require(source.id == manifest.id && source.type == manifest.type &&
            (source.versionCode == 0 || source.versionCode == manifest.versionCode)) { "安装包与市场条目不一致" }
        unsupported(manifest)?.let { throw IllegalArgumentException(it) }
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
        unsupported(checked.runtime)?.let { throw IllegalArgumentException(it) }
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
        save(published.value.mapNotNull { if (it.id == id) next else it })
        if (next == null) runCatching { files.remove(old.key()) }
        Unit
    }

    fun bytes(record: PluginRecord): ByteArray = checkNotNull(files.read(record.key(), MAX_PLUGIN_DOWNLOAD_BYTES.toInt()))

    fun verifyInstalled(record: PluginRecord): InspectedPackage {
        val checked = inspect(bytes(record))
        check(checked.runtime == record.manifest && checked.signerSha256 == record.signerSha256)
        unsupported(checked.runtime)?.let { error(it) }
        return checked
    }

    /** Unrelated edits preserve the record instance. Re-enabling an old installation never revives its page. */
    internal inner class WebSession(val record: PluginRecord) {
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
