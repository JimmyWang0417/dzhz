package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.*
import com.xjtu.toolbox.platform.CollectionRows.Format
import kotlinx.serialization.json.Json

/** One RDB per namespace. Only selected document keys use rows. Other keys stay in the
 * original store. A committed empty document marker prevents resurrecting legacy data. */
internal class RowDocuments(
    private val db: ReplayDatabase,
    private val legacy: KeyValueStore,
    private val format: (String) -> Format?,
) : ProcessSnapshotStore, KeyValueStore by legacy {
    private var inside = false
    private var initialized = false
    private fun quote(s: String): String {
        require('\u0000' !in s)
        return "'" + s.replace("'", "''") + "'"
    }

    // The mixed schedule namespace also holds timetable keys in the original file.
    // Reload those keys on explicit cross-process reads, using a consistent lock order.
    override fun <T> withFreshSnapshot(block: () -> T): T =
        transaction { legacy.withFreshSnapshot(block) }

    private fun <T> transaction(block: () -> T): T = synchronizedBlock(db) {
        if (inside) return@synchronizedBlock block()
        db.begin()
        inside = true
        try {
            if (!initialized) {
                db.execute("CREATE TABLE IF NOT EXISTS documents(k TEXT PRIMARY KEY, stamp TEXT NOT NULL)")
                db.execute("CREATE TABLE IF NOT EXISTS entries(k TEXT NOT NULL, p TEXT NOT NULL, v TEXT NOT NULL, PRIMARY KEY(k,p))")
            }
            val result = block()
            db.commit()
            initialized = true
            result
        } catch (e: Throwable) {
            try { db.rollback() } catch (failure: Throwable) { e.addSuppressed(failure) }
            throw e
        } finally { inside = false }
    }

    private fun rows(k: String) = db.query("SELECT p,v FROM entries WHERE k=$k") { it.text(0) to it.text(1) }.toMap()
    private fun stamp(k: String) = db.query("SELECT stamp FROM documents WHERE k=$k") { it.text(0) }.singleOrNull()

    private fun write(k: String, value: String?, type: Format) {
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
        val old = rows(k)
        for (p in old.keys - next.keys) db.execute("DELETE FROM entries WHERE k=$k AND p=${quote(p)}")
        for ((p, v) in next) if (old[p] != v) {
            db.execute("INSERT OR REPLACE INTO entries(k,p,v) VALUES($k,${quote(p)},${quote(v)})")
        }
        if (stamp(k) != prefix) db.execute("INSERT OR REPLACE INTO documents(k,stamp) VALUES($k,${quote(prefix)})")
    }

    override fun getString(key: String): String? {
        val type = format(key) ?: return legacy.getString(key)
        return transaction {
            val k = quote(key)
            val marker = stamp(k)
            if (marker == null) {
                val original = legacy.getString(key) ?: return@transaction null
                write(k, original, type)
                val migrated = read(k, type, checkNotNull(stamp(k)))
                if (type == Format.STRING) check(original == migrated)
                else check(Json.parseToJsonElement(original.substringAfterPrefix(type)) ==
                    Json.parseToJsonElement(migrated.substringAfterPrefix(type)))
                migrated
            } else if (marker == "-") null else read(k, type, marker)
        }
    }

    private fun String.substringAfterPrefix(type: Format) = if (type == Format.TIMED) substringAfter('\n') else this
    private fun read(k: String, type: Format, marker: String): String = when (type) {
        Format.STRING -> rows(k).getValue("")
        Format.JSON -> CollectionRows.join(rows(k))
        Format.TIMED -> marker + "\n" + CollectionRows.join(rows(k))
    }
    override fun putString(key: String, value: String?) {
        val type = format(key) ?: return legacy.putStringDurably(key, value)
        transaction { write(quote(key), value, type) }
    }
    override fun putStringDurably(key: String, value: String?) = putString(key, value)
    override fun remove(key: String) = putString(key, null)
    override fun contains(key: String) = getString(key) != null
    override fun keys(): Set<String> = withFreshSnapshot {
        val keys = legacy.keys().toMutableSet()
        db.query("SELECT k,stamp FROM documents") { it.text(0) to it.text(1) }.forEach { (k,v) ->
            if (v == "-") keys.remove(k) else keys.add(k)
        }
        keys
    }
    override fun clear() = transaction {
        db.execute("DELETE FROM entries")
        db.execute("UPDATE documents SET stamp='-'")
        legacy.clear()
    }
}
