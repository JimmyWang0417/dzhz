package com.xjtu.toolbox.data

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import com.xjtu.toolbox.agent.AgentSessionStore
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.library.LibraryLog
import com.xjtu.toolbox.library.LibraryMark
import com.xjtu.toolbox.platform.androidPreferenceProvider
import com.xjtu.toolbox.util.AppJson
import java.io.File
import java.io.IOException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors

private const val INDEX = "index.json"
private const val SESSIONS = "agent_sessions"
@Volatile private var storage: RecordStorage? = null

internal fun installRecordStorage(context: Context, exportLegacy: Boolean = false) {
    val backend = RecordStorage(context)
    if (exportLegacy) {
        try {
            backend.exportLegacy()
        } finally {
            backend.close()
        }
        return
    }
    storage = backend
    androidPreferenceProvider = ::recordPreferences
    FeedbackStore.prependTicket = backend::prependTicket
    LibraryLog.markBackend = backend
    AgentSessionStore.indexBackend = backend
}

internal fun uninstallRecordStorage() {
    androidPreferenceProvider = null
    AgentSessionStore.indexBackend = null
    FeedbackStore.prependTicket = null
    LibraryLog.markBackend = null
    storage?.close()
    storage = null
}

internal fun recordPreferenceNames() = storage?.names().orEmpty().filterNot { it.startsWith(SESSIONS) }.toSet()
internal fun sessionIndexDirectories() = storage?.names().orEmpty().filter { it.startsWith(SESSIONS) }.toSet()

internal fun recordPreferences(context: Context, name: String): SharedPreferences {
    val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    val backend = storage ?: return prefs
    if (name.startsWith(SESSIONS) || !RecordCodec.handlesStore(name)) return prefs
    return RecordPreferences(backend, name, prefs)
}

internal fun readSessionIndex(file: File): String? {
    val backend = storage
    return if (backend != null && backend.handles(file)) backend.read(file)
    else file.takeIf { it.isFile }?.readText()
}

internal fun writeSessionIndex(file: File, value: String?) {
    val backend = storage
    if (backend != null && backend.handles(file)) backend.setIndex(file, value)
    else writeFile(file, value)
}

private fun writeFile(file: File, value: String?) {
    if (value == null) {
        check(!file.exists() || file.delete())
        return
    }
    val target = AtomicFile(file)
    val out = target.startWrite()
    try {
        out.write(value.toByteArray())
        target.finishWrite(out)
    } catch (e: Exception) {
        target.failWrite(out)
        throw e
    }
}

/**
 * 旧的同步接口需要写后即读。将导入、读写、回退串行化，避免归档和后台任务同时搬同一键。
 * 只在首次读到旧值时导入。先提交 Room，再删除旧副本；中断后以已提交的 Room 为准。
 */
internal class RecordStorage(
    private val context: Context,
    private val readLegacyIndex: (File) -> String = { it.readText() },
) : AgentSessionStore.IndexBackend, LibraryLog.MarkBackend {
    private val worker = Executors.newSingleThreadExecutor()
    private val database = lazy { RecordDatabase.open(context) }
    private val dao get() = database.value.records()

    private fun <T> serial(action: () -> T): T = try {
        worker.submit<T> { action() }.get()
    } catch (e: ExecutionException) {
        throw e.cause ?: e
    }

    fun close() {
        if (database.isInitialized()) database.value.close()
        worker.shutdown()
    }

    fun names() = serial { dao.stores() }
    fun keys(store: String) = serial { dao.keys(store) }

    private fun migrate(store: String, key: String, old: String) {
        if (key !in dao.keys(store)) {
            val rows = RecordCodec.split(store, key, old)
            dao.applyChanges(store, false, mapOf(key to rows))
        }
    }

    private fun migratePreference(store: String, key: String, prefs: SharedPreferences) {
        val old = prefs.getString(key, null) ?: return
        migrate(store, key, old)
        if (!prefs.edit().remove(key).commit()) {
            // commit 失败时内存已删、磁盘可能仍有旧值。恢复后，下次删除会先重试清理旧副本。
            prefs.edit().putString(key, old).apply()
            error("旧记录清理失败") // l10n-ignore
        }
    }

    private fun snapshot(store: String, key: String) =
        dao.read(store, key)?.let { RecordCodec.join(store, key, it) }

    fun readPreference(store: String, key: String, prefs: SharedPreferences) = serial {
        migratePreference(store, key, prefs)
        snapshot(store, key)
    }

    fun update(store: String, prefs: SharedPreferences, clear: Boolean, changes: Map<String, String?>) = serial {
        // 旧副本必须先移入 Room，以免删除一个尚未迁移的键后，旧值在下次启动复活。
        val keys = if (clear) prefs.all.keys.filter { RecordCodec.handles(store, it) } else changes.keys
        for (key in keys) migratePreference(store, key, prefs)
        dao.applyChanges(store, clear, changes.mapValues { (key, raw) -> raw?.let { RecordCodec.split(store, key, it) } })
    }

    override fun handles(file: File): Boolean {
        val dir = file.parentFile ?: return false
        return file.name == INDEX && dir.parentFile == context.filesDir && RecordCodec.handles(dir.name, INDEX)
    }

    private fun migrateIndex(file: File) {
        if (!file.isFile) return
        val legacy = try {
            readLegacyIndex(file)
        } catch (_: IOException) {
            return
        }
        migrate(file.parentFile!!.name, INDEX, legacy)
        check(file.delete())
    }

    override fun read(file: File) = serial {
        migrateIndex(file)
        snapshot(file.parentFile!!.name, INDEX)
    }

    override fun write(file: File, value: String) = setIndex(file, value)

    fun setIndex(file: File, value: String?) = serial {
        // 显式删除时也清掉无法读取的旧索引，避免它在权限恢复后重新导入。
        if (value == null) {
            check(!file.exists() || file.delete())
        } else {
            migrateIndex(file)
        }
        val store = file.parentFile!!.name
        dao.applyChanges(store, false, mapOf(INDEX to value?.let { RecordCodec.split(store, INDEX, it) }))
    }

    fun prependTicket(store: String, id: String, payload: String): Boolean {
        if (!RecordCodec.handles(store, "tickets") || id.length > 4096 ||
            id.startsWith("#") || '\u0000' in id || payload.length > 65536
        ) return false
        return serial {
            migratePreference(store, "tickets", context.getSharedPreferences(store, Context.MODE_PRIVATE))
            dao.prependTicket(store, id, payload)
        }
    }

    override fun last(store: String): LibraryMark? = serial {
        migratePreference(store, "marks", context.getSharedPreferences(store, Context.MODE_PRIVATE))
        if (dao.supportsMarks(store)) {
            dao.lastMark(store)?.let { runCatching { AppJson.decodeFromString<LibraryMark>(it) }.getOrNull() }
        } else {
            snapshot(store, "marks")?.let { runCatching { AppJson.decodeFromString<List<LibraryMark>>(it).lastOrNull() }.getOrNull() }
        }
    }

    override fun append(store: String, mark: LibraryMark, oldestExclusive: Long, limit: Int) = serial {
        migratePreference(store, "marks", context.getSharedPreferences(store, Context.MODE_PRIVATE))
        val payload = AppJson.encodeToString(mark)
        if (payload.length > 65536 || !dao.supportsMarks(store)) return@serial false
        dao.appendMark(store, payload, mark.at, oldestExclusive, limit)
        true
    }

    // 过渡构建只在启动阶段运行，逐键确认旧格式已经写回再移除 Room 记录。中断后可重试。
    fun exportLegacy() = serial {
        for (store in dao.stores()) for (key in dao.keys(store)) {
            val raw = checkNotNull(snapshot(store, key))
            if (store.startsWith(SESSIONS)) {
                val file = File(File(context.filesDir, store), INDEX)
                writeFile(file, raw)
                check(file.readText() == raw)
            } else {
                val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)
                check(prefs.edit().putString(key, raw).commit())
            }
            dao.applyChanges(store, false, mapOf(key to null))
        }
    }
}
