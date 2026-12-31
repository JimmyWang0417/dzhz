package com.xjtu.toolbox.platform

import java.io.File
import java.io.FileOutputStream
import java.nio.file.AccessDeniedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermission
import java.nio.file.attribute.PosixFilePermissions
import java.util.Properties
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

@Volatile
var keyValueStoreRootOverride: File? = null

/** JVM 偏好存储实际落盘变更后的轻量观察者（跳过排除的内部/凭据 store，且在锁外回调）。 */
@Volatile
var keyValueStoreWriteObserver: ((storeName: String) -> Unit)? = null

/** 本端普通键值存储的根目录。 */
fun keyValueStoreRoot(): File =
    keyValueStoreRootOverride
        ?: System.getProperty("xjtu.toolbox.keyValueRoot")?.let { File(it) }
        ?: JvmAppDirs.dataRoot()

private val stores = ConcurrentHashMap<File, JvmFileKeyValueStore>()

private const val REPLACE_ATTEMPTS = 5

/** 普通和安全存储工厂共用同一个文件实例；以实际路径为键，而非工厂名。 */
fun jvmFileKeyValueStore(file: File): KeyValueStore = storeFor(file)

private fun storeFor(file: File, retainCorruptCopy: Boolean = true): JvmFileKeyValueStore {
    val canonical = file.canonicalFile
    return stores.computeIfAbsent(canonical) { JvmFileKeyValueStore(it, retainCorruptCopy) }
}

/** 保留现有句柄的同一把锁和内存状态，避免删除后重新打开产生第二个快照。 */
fun wipeJvmFileKeyValueStore(file: File) {
    val canonical = file.canonicalFile
    stores.compute(canonical) { _, existing ->
        if (existing != null) {
            existing.wipe()
        } else if (StoreWriteGate.allowsWrites) {
            // 用户主动删除时无需先解析文件：损坏的文件也必须能清掉。
            Files.deleteIfExists(canonical.toPath())
        }
        existing
    }
}

/** JVM 端支持在单次锁与原子落盘中同步更新键值及侧挂 `#written_at` 时间戳的存储接口。 */
interface WrittenAtKeyValueStore : KeyValueStore {
    /** 原子写入或删除键值及其侧挂 `#written_at`；[writtenAtMs] 为 null 或删除键时一并移除旧戳。 */
    fun putWithWrittenAt(key: String, value: String?, writtenAtMs: Long?)

    /** 原子删除键及其侧挂 `#written_at`。 */
    fun removeWithWrittenAt(key: String) = putWithWrittenAt(key, null, null)
}

/** Properties 文件格式不变。凭据保护由上层包装器负责。 */
internal class JvmFileKeyValueStore(
    private val file: File,
    private val retainCorruptCopy: Boolean = true,
) : WrittenAtKeyValueStore {
    private val lock = Any()
    private val storeName = file.name.removeSuffix(".properties")
    /** 原件读不出来又没能留底时为 false：宁可不写，也不拿空表盖掉原件。 */
    private var writable = true
    private var props = load()

    private fun shouldStamp(key: String): Boolean =
        !isWrittenAtExcludedStore(storeName) && !key.endsWith(WRITTEN_AT_SUFFIX)

    /** 坏文件不让整个应用起不来：挪成 `.corrupt` 留底，从空表开始。 */
    private fun load(): Properties {
        val loaded = Properties()
        if (!file.exists()) return loaded
        try {
            file.inputStream().use { loaded.load(it) }
        } catch (e: Exception) {
            loaded.clear()
            val recovered = StoreWriteGate.allowsWrites && runCatching {
                if (retainCorruptCopy) {
                    Files.move(file.toPath(), file.toPath().resolveSibling("${file.name}.corrupt"),
                        StandardCopyOption.REPLACE_EXISTING)
                } else {
                    Files.deleteIfExists(file.toPath())
                }
            }.isSuccess
            if (!recovered) writable = false
            val action = when {
                !recovered -> "本次不写入"
                retainCorruptCopy -> "已另存为 .corrupt"
                else -> "已清除损坏缓存"
            }
            Log.w("KeyValueStore", "${file.name} 读取失败，$action", e)
        }
        return loaded
    }

    private fun persist(next: Properties) {
        if (!StoreWriteGate.allowsWrites || !writable) return
        val target = file.toPath().toAbsolutePath()
        val dir = target.parent
        Files.createDirectories(dir)
        val temp = if (Files.getFileStore(dir).supportsFileAttributeView("posix")) {
            Files.createTempFile(dir, ".store-", ".tmp", PosixFilePermissions.asFileAttribute(
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)))
        } else {
            Files.createTempFile(dir, ".store-", ".tmp")
        }
        try {
            FileOutputStream(temp.toFile()).use {
                next.store(it, null)
                it.fd.sync()
            }
            // 原子替换不可用时直接失败，不回退到截断旧文件。
            replaceAtomically(temp, target)
        } finally {
            runCatching { Files.deleteIfExists(temp) }
        }
    }

    /** Windows 上目标文件被杀毒、索引短暂打开时替换会被拒，稍等重试几次。 */
    private fun replaceAtomically(from: Path, to: Path) {
        var attempt = 0
        while (true) {
            try {
                Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                return
            } catch (e: FileSystemException) {
                // 只重试「被占用」：拒绝访问，或共享冲突（Windows 报成不带子类的 FileSystemException）
                val busy = e is AccessDeniedException || e.javaClass == FileSystemException::class.java
                if (!busy || ++attempt >= REPLACE_ATTEMPTS) throw e
                Thread.sleep(20L * attempt)
            }
        }
    }

    private fun mutateLocked(block: (Properties) -> Unit): Boolean {
        val next = Properties().apply { putAll(props) }
        block(next)
        val changed = next != props
        persist(next)
        // 写入失败不发布新快照；只读模式维持原来的内存编辑语义。
        props = next
        return changed && StoreWriteGate.allowsWrites && writable && !isWrittenAtExcludedStore(storeName)
    }

    private fun mutate(block: (Properties) -> Unit) {
        val shouldNotify = synchronized(lock) { mutateLocked(block) }
        if (shouldNotify) keyValueStoreWriteObserver?.invoke(storeName)
    }

    private fun applyPutString(target: Properties, key: String, value: String?) {
        if (value == null) {
            target.remove(key)
            if (shouldStamp(key)) target.remove(key + WRITTEN_AT_SUFFIX)
        } else {
            target.setProperty(key, value)
            if (shouldStamp(key)) {
                target.setProperty(key + WRITTEN_AT_SUFFIX, Clock.System.now().toEpochMilliseconds().toString())
            }
        }
    }

    override fun getString(key: String): String? = synchronized(lock) { props.getProperty(key) }

    override fun putString(key: String, value: String?) = mutate { applyPutString(it, key, value) }

    override fun putStringDurably(key: String, value: String?) {
        val shouldNotify = synchronized(lock) {
            check(StoreWriteGate.allowsWrites && writable) { "偏好存储不可写" }
            mutateLocked { applyPutString(it, key, value) }
        }
        if (shouldNotify) keyValueStoreWriteObserver?.invoke(storeName)
    }

    override fun putWithWrittenAt(key: String, value: String?, writtenAtMs: Long?) = mutate { target ->
        val stampable = !key.endsWith(WRITTEN_AT_SUFFIX)
        val atKey = key + WRITTEN_AT_SUFFIX
        if (value == null) {
            target.remove(key)
            if (stampable) target.remove(atKey)
        } else {
            target.setProperty(key, value)
            if (writtenAtMs != null && shouldStamp(key)) {
                target.setProperty(atKey, writtenAtMs.toString())
            } else if (stampable) {
                target.remove(atKey)
            }
        }
    }

    override fun getBoolean(key: String, default: Boolean): Boolean =
        getString(key)?.toBooleanStrictOrNull() ?: default

    override fun putBoolean(key: String, value: Boolean) = putString(key, value.toString())

    override fun getInt(key: String, default: Int): Int =
        getString(key)?.toIntOrNull() ?: default

    override fun putInt(key: String, value: Int) = putString(key, value.toString())

    override fun getStringSet(key: String): Set<String>? =
        getString(key)?.split('\u0000')?.filter { it.isNotEmpty() }?.toSet()

    override fun putStringSet(key: String, value: Set<String>) =
        putString(key, value.joinToString("\u0000"))

    override fun remove(key: String) = mutate {
        it.remove(key)
        if (shouldStamp(key)) it.remove(key + WRITTEN_AT_SUFFIX)
    }

    override fun contains(key: String): Boolean = synchronized(lock) { props.containsKey(key) }

    override fun keys(): Set<String> = synchronized(lock) {
        if (!retainCorruptCopy && !writable && StoreWriteGate.allowsWrites) {
            writable = true
            props = load()
        }
        check(retainCorruptCopy || writable) { "无法读取或清除损坏的缓存" }
        props.stringPropertyNames().filterNot { it.endsWith(WRITTEN_AT_SUFFIX) }.toSet()
    }

    override fun clear() = mutate { it.clear() }

    override fun replaceAllDurably(entries: Map<String, String>) {
        val shouldNotify = synchronized(lock) {
            check(StoreWriteGate.allowsWrites && writable) { "偏好存储不可写" }
            mutateLocked { next ->
                next.clear()
                val now = Clock.System.now().toEpochMilliseconds().toString()
                for ((key, value) in entries) {
                    next.setProperty(key, value)
                    if (shouldStamp(key)) {
                        next.setProperty(key + WRITTEN_AT_SUFFIX, now)
                    }
                }
            }
        }
        if (shouldNotify) keyValueStoreWriteObserver?.invoke(storeName)
    }

    internal fun wipe() {
        val shouldNotify = synchronized(lock) {
            val hadData = props.isNotEmpty() || file.exists()
            if (StoreWriteGate.allowsWrites) {
                Files.deleteIfExists(file.toPath())
                writable = true
            }
            props.clear()
            hadData && StoreWriteGate.allowsWrites && !isWrittenAtExcludedStore(storeName)
        }
        if (shouldNotify) keyValueStoreWriteObserver?.invoke(storeName)
    }
}

actual fun keyValueStore(name: String, retainCorruptCopy: Boolean): KeyValueStore =
    storeFor(File(keyValueStoreRoot(), "$name.properties"), retainCorruptCopy)

/** 仅测试用：直接从磁盘读取，不经过生产实例缓存。 */
internal fun newJvmFileKeyValueStore(name: String): KeyValueStore =
    JvmFileKeyValueStore(File(keyValueStoreRoot(), "$name.properties"))
