package com.xjtu.toolbox.platform

import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.CollectionRows.Format
import com.xjtu.toolbox.util.AppJson

/** One RDB per namespace. Only selected document keys use rows. Other keys stay in the
 * original store. A committed empty document marker prevents resurrecting legacy data. */
class RowDocuments(
    private val db: ReplayDatabase,
    private val legacy: KeyValueStore,
    private val format: (String) -> Format?,
) : ProcessSnapshotStore, CollectionRows.Store, KeyValueStore by legacy {
    @kotlin.concurrent.Volatile
    private var onWrite: (() -> Unit)? = null

    fun withWriteObserver(observer: (() -> Unit)?): RowDocuments = apply { onWrite = observer }

    private var inside = false
    private var initialized = false
    private var txMutated = false
    private var transactionFailure: Throwable? = null
    // API 17 cursors use a separate reader. Remember only successful writes for the
    // duration of the outer transaction, including deletions (path mapped to null).
    private class Changes {
        val paths = mutableMapOf<String, MutableMap<String, String?>>()
        val stamps = mutableMapOf<String, String>()
        val sanitized = mutableSetOf<String>()
        var cleared = false
    }
    private var changes: Changes? = null

    private fun consumeLegacyPending(): Boolean =
        (legacy as? RowSnapshotStore)?.consumePendingWrite() == true

    private fun notifyAfterLegacyWrite() {
        val shouldNotify = synchronizedBlock(db) {
            if (inside) false else consumeLegacyPending()
        }
        if (shouldNotify) onWrite?.invoke()
    }

    private fun createSchema() {
        db.execute("CREATE TABLE IF NOT EXISTS documents(k TEXT PRIMARY KEY, stamp TEXT NOT NULL)")
        db.execute("CREATE TABLE IF NOT EXISTS entries(k TEXT NOT NULL, p TEXT NOT NULL, v TEXT NOT NULL, PRIMARY KEY(k,p))")
        db.execute("CREATE TABLE IF NOT EXISTS activity_sanitization(k TEXT PRIMARY KEY, version INTEGER NOT NULL)")
    }

    // The mixed schedule namespace also holds timetable keys in the original file.
    // Reload those keys on explicit cross-process reads, using a consistent lock order.
    override fun <T> withFreshSnapshot(block: () -> T): T = transaction(mixed = true) {
        legacy.withFreshSnapshot {
            val result = block()
            transactionFailure?.let { throw it }
            result
        }
    }

    private fun <T> transaction(
        mixed: Boolean = false,
        notify: Boolean = true,
        block: () -> T,
    ): T {
        var shouldNotify = false
        val result = synchronizedBlock(db) {
            if (inside) {
                try {
                    return@synchronizedBlock block()
                } catch (failure: Throwable) {
                    if (transactionFailure == null) transactionFailure = failure
                    throw failure
                }
            }
            val separateReader = !db.readsOwnWrites
            // Publish only empty schema before the first separate read. All data and
            // migration markers still commit or roll back together under the writer lock.
            if (!initialized && separateReader) createSchema()
            db.begin()
            var committed = false
            inside = true
            txMutated = false
            try {
                if (separateReader) changes = Changes()
                if (!initialized && !separateReader) createSchema()
                fun commit() {
                    transactionFailure?.let { throw it }
                    db.commit()
                    committed = true
                    initialized = true
                }
                if (mixed && legacy is RowSnapshotStore) legacy.withRowCommit(::commit, block)
                else block().also { commit() }
            } catch (e: Throwable) {
                if (!committed) {
                    try { db.rollback() } catch (failure: Throwable) { e.addSuppressed(failure) }
                }
                throw e
            } finally {
                // A non-row writer may already be waiting for this lock to drain its notification.
                if (notify && committed) shouldNotify = consumeLegacyPending() || txMutated
                txMutated = false
                changes = null
                inside = false
                transactionFailure = null
            }
        }
        if (shouldNotify) onWrite?.invoke()
        return result
    }

    private fun rows(key: String): Map<String, String> {
        val pending = changes
        val rows = mutableMapOf<String, String>()
        if (pending?.cleared != true) {
            db.query("SELECT p,v FROM entries WHERE k=${quote(key)}") { it.text(0) to it.text(1) }.toMap(rows)
        }
        pending?.paths?.get(key)?.forEach { (path, value) ->
            if (value == null) rows.remove(path) else rows[path] = value
        }
        return rows
    }

    private fun entry(key: String, path: String, existenceOnly: Boolean = false): String? {
        val pending = changes
        val paths = pending?.paths?.get(key)
        if (paths != null && path in paths) return paths[path]
        if (pending?.cleared == true) return null
        val column = if (existenceOnly) "1" else "v"
        return db.query("SELECT $column FROM entries WHERE k=${quote(key)} AND p=${quote(path)}") {
            if (existenceOnly) "" else it.text(0)
        }.singleOrNull()
    }

    private fun setEntry(key: String, path: String, value: String?) {
        val k = quote(key)
        val p = quote(path)
        if (value == null) db.execute("DELETE FROM entries WHERE k=$k AND p=$p")
        else db.execute("INSERT INTO entries(k,p,v) VALUES($k,$p,${quote(value)}) " +
            "ON CONFLICT(k,p) DO UPDATE SET v=excluded.v WHERE v<>excluded.v")
        changes?.paths?.getOrPut(key) { mutableMapOf() }?.set(path, value)
    }

    private fun stamp(key: String): String? {
        changes?.stamps?.get(key)?.let { return it }
        val existing = db.query("SELECT stamp FROM documents WHERE k=${quote(key)}") { it.text(0) }.singleOrNull()
        return if (existing != null && changes?.cleared == true) "-" else existing
    }

    private fun setStamp(key: String, marker: String) {
        db.execute("INSERT OR REPLACE INTO documents(k,stamp) VALUES(${quote(key)},${quote(marker)})")
        changes?.stamps?.set(key, marker)
    }

    private class Document(val stamp: String, val entries: Map<String, String>)

    private fun prepare(value: String?, type: Format): Document {
        val prefix = when {
            value == null -> "-"
            type == Format.TIMED -> value.substringBefore('\n').also { require(it.toLongOrNull() != null && '\n' in value) }
            else -> "+"
        }
        val next = when {
            value == null -> emptyMap()
            type == Format.STRING -> mapOf("" to value)
            else -> CollectionRows.split(if (type == Format.TIMED) value.substringAfter('\n') else value)
        }
        return Document(prefix, next)
    }

    private fun write(key: String, value: String?, type: Format) = write(key, prepare(value, type))

    private fun write(key: String, document: Document) {
        val old = rows(key)
        val next = document.entries
        for (p in old.keys - next.keys) { setEntry(key, p, null); txMutated = true }
        for ((p, v) in next) if (old[p] != v) { setEntry(key, p, v); txMutated = true }
        if (stamp(key) != document.stamp) { setStamp(key, document.stamp); txMutated = true }
    }

    private fun migrate(key: String, type: Format, onMalformed: ((String) -> Unit)? = null): String? {
        val existing = stamp(key)
        if (existing == "-") return existing
        val sanitize = isActivitySnapshot(key, type)
        if (existing != null && (!sanitize || changes?.sanitized?.contains(key) == true || changes?.cleared != true && db.query(
                "SELECT version FROM activity_sanitization WHERE k=${quote(key)}",
            ) { it.long(0) }.singleOrNull() == ACTIVITY_SANITIZATION_VERSION)
        ) return existing
        var legacyReadable = true
        var document: Document? = null
        val safe = legacy.withFreshSnapshot {
            val original = legacy.getString(key) ?: return@withFreshSnapshot null
            val clean = try {
                cleanSnapshot(key, type, original).also {
                    if (existing == null) document = prepare(it, type)
                }
            } catch (invalid: IllegalArgumentException) {
                if (existing == null) {
                    // Reads let the owning codec recover. A partial row edit must not
                    // silently replace a damaged document with an empty collection.
                    if (onMalformed == null) throw invalid
                    onMalformed(original)
                }
                // A malformed fallback must not replace the committed snapshot.
                legacyReadable = false
                return@withFreshSnapshot null
            }
            if (clean != original) legacy.putStringDurably(key, clean)
            clean
        }
        if (existing != null) {
            if (existing != "-") scrubStoredSnapshot(key, type, existing)
            if (legacyReadable) markActivitySanitized(key)
            return existing
        }
        if (safe == null) return null
        val prevMutated = txMutated
        write(key, checkNotNull(document))
        // Pure legacy-to-RDB format migration on read is not a logical data change.
        txMutated = prevMutated
        // A separate reader sees the committed base plus the successful write plan.
        // Transaction-bound cursors read the actual inserted rows here.
        val marker = checkNotNull(stamp(key))
        val migrated = read(key, type, marker)
        if (type == Format.STRING) check(safe == migrated)
        else check(AppJson.parseToJsonElement(safe.substringAfterPrefix(type)) ==
            AppJson.parseToJsonElement(migrated.substringAfterPrefix(type)))
        if (sanitize) markActivitySanitized(key)
        return marker
    }

    private fun markActivitySanitized(key: String) {
        // A staged cleanup may still fail to publish after the database commits.
        // Recheck the original file next time before recording the durable marker.
        if (legacy is RowSnapshotStore && legacy.hasPendingChange(key)) return
        db.execute("INSERT OR REPLACE INTO activity_sanitization(k,version) VALUES(${quote(key)},$ACTIVITY_SANITIZATION_VERSION)")
        changes?.sanitized?.add(key)
    }

    private fun isActivitySnapshot(key: String, type: Format) =
        type == Format.TIMED && StoreLmsCache.isActivitySnapshotKey(key)

    private fun cleanSnapshot(key: String, type: Format, value: String): String {
        if (!isActivitySnapshot(key, type)) return value
        val separator = value.indexOf('\n')
        require(separator >= 0)
        val payload = AppJson.parseToJsonElement(value.substring(separator + 1))
        val clean = StoreLmsCache.withoutTemporaryMedia(key, payload)
        return if (clean == payload) value else value.substring(0, separator + 1) + clean
    }

    private fun scrubStoredSnapshot(key: String, type: Format, marker: String) {
        val value = read(key, type, marker)
        val clean = cleanSnapshot(key, type, value)
        if (clean != value) write(key, clean, type)
    }

    override fun supportsRows(key: String): Boolean =
        when (format(key)) {
            Format.JSON, Format.TIMED -> true
            else -> false
        }

    override fun <T> editRows(key: String, block: CollectionRows.Editor.() -> T): T {
        val type = format(key)
        require(type == Format.JSON || type == Format.TIMED)
        return transaction(mixed = true) {
            val marker = migrate(key, type)
            var stamp = marker?.toLongOrNull()
            var active = true
            var rootChanged = false
            var entriesChanged = false
            val editor = CollectionRows.Editor(
                read = { p ->
                    check(active)
                    entry(key, p)
                },
                write = { p, value ->
                    check(active)
                    entriesChanged = true
                    if (p.isEmpty()) rootChanged = true
                    setEntry(key, p, value)
                    txMutated = true
                },
                readStamp = { check(active); stamp },
                writeStamp = {
                    check(active)
                    require(type == Format.TIMED)
                    stamp = it
                },
            )
            try {
                val result = editor.block()
                val timestampChanged = stamp != marker?.toLongOrNull()
                if (rootChanged || timestampChanged) {
                    val hasRoot = entry(key, "", existenceOnly = true) != null
                    require(hasRoot || rootChanged) { "Timestamp requires a document root" }
                    val next = when {
                        !hasRoot -> "-"
                        type == Format.TIMED -> requireNotNull(stamp).toString()
                        else -> "+"
                    }
                    if (next != marker) { setStamp(key, next); txMutated = true }
                }
                if (entriesChanged && isActivitySnapshot(key, type)) {
                    stamp(key)?.takeUnless { it == "-" }?.let { scrubStoredSnapshot(key, type, it) }
                }
                result
            } finally {
                active = false
            }
        }
    }

    override fun getString(key: String): String? {
        val type = format(key) ?: return legacy.getString(key)
        return transaction {
            var fallback: String? = null
            val marker = migrate(key, type) { raw ->
                // Never expose playback URLs from an activity snapshot we couldn't sanitize.
                if (!isActivitySnapshot(key, type)) fallback = raw
            }
            marker?.takeUnless { it == "-" }?.let { read(key, type, it) } ?: fallback
        }
    }

    private fun String.substringAfterPrefix(type: Format) = if (type == Format.TIMED) substringAfter('\n') else this
    private fun read(key: String, type: Format, marker: String): String = when (type) {
        Format.STRING -> rows(key).getValue("")
        Format.JSON -> CollectionRows.join(rows(key))
        Format.TIMED -> marker + "\n" + CollectionRows.join(rows(key))
    }
    override fun putString(key: String, value: String?) {
        val type = format(key)
        if (type == null) {
            legacy.putStringDurably(key, value)
            notifyAfterLegacyWrite()
            return
        }
        transaction { write(key, value?.let { cleanSnapshot(key, type, it) }, type) }
    }
    override fun putStringDurably(key: String, value: String?) = putString(key, value)
    override fun putBoolean(key: String, value: Boolean) {
        legacy.putBoolean(key, value)
        notifyAfterLegacyWrite()
    }
    override fun putInt(key: String, value: Int) {
        legacy.putInt(key, value)
        notifyAfterLegacyWrite()
    }
    override fun putLong(key: String, value: Long) {
        legacy.putLong(key, value)
        notifyAfterLegacyWrite()
    }
    override fun putFloat(key: String, value: Float) {
        legacy.putFloat(key, value)
        notifyAfterLegacyWrite()
    }
    override fun putStringSet(key: String, value: Set<String>) {
        legacy.putStringSet(key, value)
        notifyAfterLegacyWrite()
    }
    override fun keysForEviction(): Set<String> = withFreshSnapshot { keys() + legacy.keysForEviction() }
    override fun evictCachedValue(key: String) = withFreshSnapshot {
        format(key)?.let { write(key, null, it) }
        legacy.evictCachedValue(key)
    }
    override fun remove(key: String) = putString(key, null)
    override fun contains(key: String): Boolean {
        val type = format(key) ?: return legacy.contains(key)
        return transaction {
            var malformed = false
            migrate(key, type) { malformed = true }?.let { it != "-" } ?: malformed
        }
    }
    override fun keys(): Set<String> = withFreshSnapshot {
        val keys = legacy.keys().toMutableSet()
        fun applyMarker(k: String, v: String) {
            if (v == "-") keys.remove(k) else keys.add(k)
        }
        if (changes?.cleared != true) {
            db.query("SELECT k,stamp FROM documents") { it.text(0) to it.text(1) }.forEach { (k,v) -> applyMarker(k, v) }
        }
        changes?.stamps?.forEach { (k,v) -> applyMarker(k, v) }
        keys
    }
    // Publishing a legacy file and committing the RDB are two separate durable operations.
    // Report the standard unsupported result before touching either copy.
    override fun replaceAllDurably(entries: Map<String, String>) =
        super<ProcessSnapshotStore>.replaceAllDurably(entries)

    // Delegating to the old file alone would leave migrated rows behind, and
    // calling clear() would neither unlink legacy files nor survive a corrupt file.
    override fun erasePartition() {
        var shouldNotify = false
        synchronizedBlock(db) {
            check(!inside) { "Cannot erase partition inside an active transaction" }
            val hadRows = transaction(notify = false) {
                val hasAny = db.query("SELECT 1 FROM entries LIMIT 1") { 1 }.isNotEmpty() ||
                    db.query("SELECT 1 FROM documents WHERE stamp<>'-' LIMIT 1") { 1 }.isNotEmpty() ||
                    db.query("SELECT 1 FROM activity_sanitization LIMIT 1") { 1 }.isNotEmpty()
                db.execute("DELETE FROM entries")
                db.execute("UPDATE documents SET stamp='-'")
                db.execute("DELETE FROM activity_sanitization")
                changes?.apply {
                    cleared = true
                    paths.clear()
                    sanitized.clear()
                    for (key in stamps.keys.toList()) stamps[key] = "-"
                }
                hasAny
            }
            legacy.erasePartition()
            shouldNotify = consumeLegacyPending() || hadRows
        }
        if (shouldNotify) onWrite?.invoke()
    }

    override fun clear() = withFreshSnapshot {
        val hasRows = db.query("SELECT 1 FROM entries LIMIT 1") { 1 }.isNotEmpty() ||
            db.query("SELECT 1 FROM documents WHERE stamp<>'-' LIMIT 1") { 1 }.isNotEmpty()
        if (hasRows) txMutated = true
        db.execute("DELETE FROM entries")
        db.execute("UPDATE documents SET stamp='-'")
        db.execute("DELETE FROM activity_sanitization")
        changes?.apply {
            cleared = true
            paths.clear()
            sanitized.clear()
            for (key in stamps.keys.toList()) stamps[key] = "-"
        }
        legacy.clear()
    }
}

private const val ACTIVITY_SANITIZATION_VERSION = 1L

private fun quote(s: String): String {
    require('\u0000' !in s)
    return "'" + s.replace("'", "''") + "'"
}
