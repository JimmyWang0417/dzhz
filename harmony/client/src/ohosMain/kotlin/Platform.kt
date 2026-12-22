@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.coroutines.InternalCoroutinesApi::class)

package com.xjtu.toolbox.platform

import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.SnapshotTransaction
import com.xjtu.toolbox.harmony.RowSnapshotStore
import com.xjtu.toolbox.harmony.snapshot.acquire_snapshot_lock
import com.xjtu.toolbox.harmony.isPhoneSessionStore
import com.xjtu.toolbox.harmony.obsoletePhoneCache
import com.xjtu.toolbox.platform.qr.QrReader
import kotlinx.cinterop.*
import kotlinx.coroutines.internal.SynchronizedObject
import kotlinx.coroutines.internal.synchronized
import kotlinx.serialization.json.Json
import platform.posix.*

actual fun base64UrlEncode(bytes: ByteArray) = UrlSafeBase64.encode(bytes)
actual fun base64UrlDecode(text: String) = UrlSafeBase64.decode(text)
actual fun qrCodeModules(text: String) = QrCodec.encode(text)
actual fun code128Modules(text: String) = Code128Codec.encode(text)
actual fun qrDecodeArgb(pixels: IntArray, width: Int, height: Int) = QrReader.decodeArgb(pixels, width, height)
actual fun deflateBytes(raw: ByteArray): ByteArray? = ZlibCodec.deflate(raw)
actual fun inflateBytes(bytes: ByteArray, maxBytes: Int) = ZlibCodec.inflate(bytes, maxBytes)
actual fun showBriefMessage(message: String) = Host.notify(message)
actual fun platformLog(level: LogLevel, tag: String, message: String, error: Throwable?) {
    // Shared logs can include private URLs and response snippets.
    if (level == LogLevel.ERROR) println("Dzhz: $tag ${error?.let { it::class.simpleName } ?: "error"}")
}
actual fun deviceInstallId(salt: String): String? = null // Shared AnonymousId persists a random installation ID, as on desktop.
actual fun classifyNetworkFailure(e: Throwable): NetworkFailure? = when {
    e.message.orEmpty().contains("timeout", true) -> NetworkFailure.TIMEOUT
    e.message.orEmpty().contains("certificate", true) -> NetworkFailure.TLS
    e is kotlinx.io.IOException -> NetworkFailure.IO
    else -> null
}
actual fun secureRandomInt(bound: Int): Int {
    require(bound > 0)
    val file = checkNotNull(fopen("/dev/urandom", "rb"))
    try {
        val bytes = IntArray(1)
        val limit = 0x80000000L / bound * bound
        while (true) {
            bytes.usePinned { check(fread(it.addressOf(0), 4uL, 1uL, file) == 1uL) }
            val n = bytes[0] and Int.MAX_VALUE
            if (n < limit) return n % bound
        }
    } finally {
        fclose(file)
    }
}

private val storeRegistry = SynchronizedObject()
private val monitors = IdentityMonitors()
actual fun <T> synchronizedBlock(lock: Any, block: () -> T): T = monitors.withLock(lock, block)

private val stores = mutableMapOf<String, KeyValueStore>()
actual fun keyValueStore(name: String, retainCorruptCopy: Boolean): KeyValueStore = synchronized(storeRegistry) {
    stores.getOrPut(name) {
        if (isPhoneSessionStore(name)) FileStore()
        else {
            val path = Host.directory + "/" + base64UrlEncode(name.encodeToByteArray())
            com.xjtu.toolbox.harmony.collectionStore(name, path, retainCorruptCopy)
        }
    }
}

internal fun clearSessionStores() = synchronized(storeRegistry) {
    val names = stores.keys.filter(::isPhoneSessionStore)
    names.forEach { name ->
        // LibraryLastSeat holds a lazy reference. Keep mixed namespaces registered
        // so that subsequent sign-outs clear that same object again.
        stores[name]?.clear()
        if (name != "agent_page_sessions") stores.remove(name)
    }
}

// Only the first controller of this process may reap abandoned imports and exports. A
// second window can be created while a picker still owns the current stage.
private var firstController = true
private val abandonedExport = Regex("export-[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}[.]part")

// Older builds used recyclable process IDs as disk keys. Remove only obsolete,
// app-generated service caches. Never touch guest data, user files or settings.
internal fun discardLegacyCampusCaches(directory: String) {
    val dir = opendir(directory) ?: return
    val cleanupExports = firstController
    firstController = false
    try {
        while (true) {
            val entry = readdir(dir) ?: break
            val file = entry.pointed.d_name.toKString()
            if (cleanupExports && (abandonedExport.matches(file) || com.xjtu.toolbox.harmony.abandonedImport(file))) {
                unlink("$directory/$file")
                continue
            }
            val encoded = file.removeSuffix(".new").removeSuffix(".bad")
            if (encoded.length !in 8..192) continue
            val name = base64UrlDecode(encoded)?.decodeToString() ?: continue
            if (base64UrlEncode(name.encodeToByteArray()) != encoded) continue
            if (obsoletePhoneCache(name)) unlink("$directory/$file")
        }
    } finally { closedir(dir) }
}

// One atomic snapshot per namespace, in the app's private filesDir. Never store credentials here.
internal fun reconciliationStore(name: String): KeyValueStore = synchronized(storeRegistry) {
    require(name.startsWith("sports_pending_write_"))
    stores.getOrPut(name) {
        FileStore(Host.directory + "/" + base64UrlEncode(name.encodeToByteArray()), requireReadable = true)
    }
}

internal class FileStore(
    private val path: String? = null,
    private val retainCorrupt: Boolean = false,
    private val requireReadable: Boolean = false,
) : RowSnapshotStore {
    // A notice transaction can post to InboxStore. Never hold the file registry
    // while entering that store's monitor: inbox readers acquire them in reverse.
    // Session-only stores keep the registry lock for atomic sign-out.
    private val guard = if (path == null) storeRegistry else SynchronizedObject()
    private fun read(strict: Boolean = requireReadable): Map<String, String> {
        if (path == null) return emptyMap()
        val file = fopen(path, "rb") ?: run {
            check(!strict || errno == ENOENT)
            return emptyMap()
        }
        try {
            check(fseek(file, 0, SEEK_END) == 0)
            val size = ftell(file)
            check(size in 1..16_777_216L)
            rewind(file)
            val bytes = ByteArray(size.toInt())
            bytes.usePinned { check(fread(it.addressOf(0), 1uL, size.toULong(), file) == size.toULong()) }
            return Json.decodeFromString(bytes.decodeToString())
        } finally { fclose(file) }
    }
    private fun initial(): Map<String, String> = runCatching { read() }.getOrElse {
        if (requireReadable) throw IllegalStateException("本地办理记录无法读取", it)
        if (retainCorrupt && path != null) rename(path, "$path.bad")
        emptyMap()
    }

    // Routed collection stores only need the old file before migration or for fallback keys.
    private val transaction = SnapshotTransaction(
        ::initial, reload = { read(strict = true) }, persist = ::persist,
        acquire = { acquire_snapshot_lock("$path.lock") }, release = { close(it) },
    )

    init {
        if (!requireReadable) transaction.data
    }

    override fun <T> withRowCommit(commit: () -> Unit, block: () -> T): T = synchronized(guard) {
        check(path != null)
        transaction.withCommit(commit, block)
    }

    override fun hasPendingChange(key: String) = synchronized(guard) { transaction.hasPendingChange(key) }

    override fun <T> withFreshSnapshot(block: () -> T): T = synchronized(guard) {
        if (path == null) block() else transaction.fresh(block)
    }

    private fun edit(change: MutableMap<String, String>.() -> Unit) = synchronized(guard) {
        transaction.edit(change)
    }

    private fun persist(next: Map<String, String>, commit: () -> Unit) {
        if (path == null) return commit()
        val bytes = Json.encodeToString(next).encodeToByteArray()
        require(bytes.size <= 16_777_216)
        val staged = "$path.new"
        val file = checkNotNull(fopen(staged, "wb"))
        try {
            try {
                bytes.usePinned { check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong()) }
                check(fflush(file) == 0 && fsync(fileno(file)) == 0)
            } finally { fclose(file) }
            commit()
            check(rename(staged, path) == 0)
        } catch (failure: Throwable) {
            unlink(staged)
            throw failure
        }
    }
    override fun getString(key: String) = synchronized(guard) { transaction.data[key] }
    override fun putString(key: String, value: String?) = edit { if (value == null) remove(key) else put(key, value) }
    override fun getBoolean(key: String, default: Boolean) = getString(key)?.toBooleanStrictOrNull() ?: default
    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())
    override fun getInt(key: String, default: Int) = getString(key)?.toIntOrNull() ?: default
    override fun putInt(key: String, value: Int) = putString(key, value.toString())
    override fun getStringSet(key: String): Set<String>? = getString(key)?.let { Json.decodeFromString<Set<String>>(it) }
    override fun putStringSet(key: String, value: Set<String>) = putString(key, Json.encodeToString(value))
    override fun remove(key: String) = putString(key, null)
    override fun contains(key: String) = getString(key) != null
    override fun keys() = synchronized(guard) { transaction.data.keys.toSet() }
    override fun clear() = edit { clear() }

    override fun erasePartition() = synchronized(guard) {
        if (path == null) transaction.edit { clear() }
        else transaction.erasePartition {
            // Keep the lock inode stable across processes. Remove the primary snapshot last.
            for (file in listOf("$path.new", "$path.bad", path)) {
                check(unlink(file) == 0 || errno == ENOENT) { "无法移除本地存储" }
            }
        }
    }
}

internal actual val usesCollectionRows: Boolean get() = true
