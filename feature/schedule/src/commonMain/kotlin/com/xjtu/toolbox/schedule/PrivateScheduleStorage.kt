package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import kotlinx.coroutines.CancellationException

/** The app-private mobile cache and custom courses for one active account generation. */
class PrivateScheduleStorage(
    accountId: String?,
    private val isCurrent: () -> Boolean,
) {
    private val name = namespace(accountId)
    private val file by lazy { keyValueStore(name, retainCorruptCopy = false) }

    val customCourses: CustomCourseStore = KeyValueCustomCourseStore(object : CollectionRows.Store {
        override fun supportsRows(key: String): Boolean =
            withFile { (this as? CollectionRows.Store)?.supportsRows(key) } == true

        override fun <T> editRows(key: String, block: CollectionRows.Editor.() -> T): T =
            synchronizedBlock(lock) {
                if (!isCurrent()) throw CancellationException(ScheduleStrings.current.errAccountSwitched)
                val rows = (file as? CollectionRows.Store)?.takeIf { it.supportsRows(key) }
                    ?: throw UnsupportedOperationException()
                rows.editRows(key) {
                    block().also { if (!isCurrent()) throw CancellationException(ScheduleStrings.current.errAccountSwitched) }
                }
            }

        override fun getString(key: String) = read(key)
        override fun putString(key: String, value: String?) = write(key, value)
        override fun getBoolean(key: String, default: Boolean) = read(key)?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = write(key, value.toString())
        override fun getInt(key: String, default: Int) = read(key)?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = write(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = withFile { getStringSet(key) }
        override fun putStringSet(key: String, value: Set<String>) = mutateFile { putStringSet(key, value) }
        override fun remove(key: String) = write(key, null)
        override fun contains(key: String) = read(key) != null
        override fun keys() = withFile { keys().filterTo(mutableSetOf(), ::isCourseKey) }.orEmpty()
        override fun clear() = clearKeys(::isCourseKey)
    }, ownerAccountId = accountId.orEmpty())

    /** Refresh the process-local view before a launcher reads a different process's edits. */
    fun reloadExternal() = synchronizedBlock(lock) {
        if (isCurrent()) file.withFreshSnapshot { Unit }
    }

    internal fun requireCurrent() {
        if (!isCurrent()) throw CancellationException(ScheduleStrings.current.errAccountSwitched)
    }

    private fun clearKeys(allowed: (String) -> Boolean) = mutateFile {
        withFreshSnapshot {
            keysForEviction().filter(allowed).forEach {
                requireCurrent()
                evictCachedValue(it)
            }
        }
    }

    /** Only server snapshots, never the custom courses in this same partition. */
    internal fun visitCachedEntries(clear: Boolean): Long = synchronizedBlock(lock) {
        requireCurrent()
        file.withFreshSnapshot {
            val bytes = file.keysForEviction().filter(::isEvictableKey).sumOf { key ->
                val size = file.getString(key)?.encodeToByteArray()?.size?.toLong() ?: 0L
                if (clear) {
                    requireCurrent()
                    file.evictCachedValue(key)
                }
                size
            }
            requireCurrent()
            bytes
        }
    }

    internal fun readCachedEntry(key: String): String? {
        require(storesCacheKey(key))
        return read(key)
    }

    internal fun writeCachedEntry(key: String, value: String?) {
        require(storesCacheKey(key))
        write(key, value)
    }

    internal fun removeIfUnchanged(key: String, expected: String): Boolean {
        require(storesCacheKey(key))
        return withFile {
            if (getString(key) != expected) return@withFile false
            putStringDurably(key, null)
            true
        } ?: false
    }

    private fun read(key: String): String? = withFile { getString(key) }

    private fun write(key: String, value: String?) = mutateFile { putStringDurably(key, value) }

    private fun <T> withFile(block: KeyValueStore.() -> T): T? = synchronizedBlock(lock) {
        if (isCurrent()) file.block() else null
    }

    private fun mutateFile(action: KeyValueStore.() -> Unit) = synchronizedBlock(lock) {
        if (!isCurrent()) throw CancellationException(ScheduleStrings.current.errAccountSwitched)
        file.action()
    }

    /** Backing store view for `KeyValueScheduleCacheStore` bound to this account generation. */
    internal fun cacheStore(): KeyValueStore = object : KeyValueStore {
        override fun getString(key: String): String? = read(key)
        override fun putString(key: String, value: String?) = write(key, value)
        override fun putStringDurably(key: String, value: String?) = write(key, value)
        override fun getBoolean(key: String, default: Boolean): Boolean = read(key)?.toBooleanStrictOrNull() ?: default
        override fun putBoolean(key: String, value: Boolean) = write(key, value.toString())
        override fun getInt(key: String, default: Int): Int = read(key)?.toIntOrNull() ?: default
        override fun putInt(key: String, value: Int) = write(key, value.toString())
        override fun getStringSet(key: String): Set<String>? = withFile { getStringSet(key) }
        override fun putStringSet(key: String, value: Set<String>) = mutateFile { putStringSet(key, value) }
        override fun remove(key: String) = write(key, null)
        override fun contains(key: String): Boolean = read(key) != null
        override fun keys(): Set<String> = withFile { keys().filterNotTo(mutableSetOf(), ::isCourseKey) }.orEmpty()
        override fun clear() = clearKeys(::isEvictableKey)
    }

    companion object {
        private val lock = Any()

        internal const val HOME_STATS_SNAPSHOT_KEY = "home_stats_snapshot_v1"
        private const val HOME_STAT_PREFIX = "home_stat_"
        private const val SCORE_ALL_TERMS_KEY = "score_all_terms"
        private const val PAGE_PREFIX = "page_"

        private fun isTimetableKey(key: String): Boolean = ScheduleCache.isTimetableKey(key)

        private fun isCourseKey(key: String) =
            key == KeyValueCustomCourseStore.KEY || key == KeyValueCustomCourseStore.BROKEN_KEY

        private fun isEvictableKey(key: String): Boolean =
            !key.startsWith("dismissed_") && storesCacheKey(key.removeSuffix(KeyValueScheduleCacheStore.AGE_SUFFIX))

        internal fun storesCacheKey(key: String): Boolean =
            isTimetableKey(key) ||
                StoreLmsCache.isSnapshotKey(key) ||
                key == OFFICIAL_DIRECTORY_INDEX ||
                key == HOME_STATS_SNAPSHOT_KEY ||
                key == "home_lms_unavailable" ||
                (key.startsWith(HOME_STAT_PREFIX) && key.length > HOME_STAT_PREFIX.length) ||
                key == SCORE_ALL_TERMS_KEY ||
                (key.startsWith(PAGE_PREFIX) && key.length > PAGE_PREFIX.length)

        private fun namespace(accountId: String?): String =
            if (accountId.isNullOrEmpty()) "mobile_schedule_guest"
            else "mobile_schedule_account_" + base64UrlEncode(accountId.encodeToByteArray())

        fun clearAccount(accountId: String) {
            require(accountId.isNotEmpty())
            synchronizedBlock(lock) {
                keyValueStore(namespace(accountId), retainCorruptCopy = false).erasePartition()
            }
        }
    }
}
