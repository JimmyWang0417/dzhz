package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** 键值缝上的 [ScheduleCacheStore]。只给选择离线课表的宿主打开独立的日程文件。 */
class KeyValueScheduleCacheStore(
    private val store: KeyValueStore,
    private val timetable: PrivateScheduleStorage? = null,
    /** 取当前毫秒时间戳。可注入，便于测试 TTL。 */
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : ScheduleCacheStore {


    private val changes = MutableStateFlow(0L)
    val revision = changes.asStateFlow()

    /** Only this adapter's timestamped cache pairs can be dropped from the session store. */
    fun visitCache(clear: Boolean): Long {
        val persisted = timetable?.visitCachedEntries(clear) ?: 0L
        val session = store.withFreshSnapshot {
            store.keys().filter { it.endsWith(AGE_SUFFIX) && !it.startsWith("dismissed_") }.sumOf { timestamp ->
                val key = timestamp.removeSuffix(AGE_SUFFIX)
                val size = store.getString(key)?.encodeToByteArray()?.size?.toLong() ?: 0L
                if (clear) {
                    timetable?.requireCurrent()
                    store.remove(key)
                    timetable?.requireCurrent()
                    store.remove(timestamp)
                }
                size
            }
        }
        if (clear) changes.update { it + 1 }
        return persisted + session
    }

    override fun readJson(key: String, ttlMs: Long): String? {
        val privateStore = privateStorageFor(key)
        if (privateStore == null) {
            val age = ageMsOfJson(key) ?: return null
            // 过期的不删：断网时的兜底（[readJsonStale]）还要读它，下次取到新的自然盖掉
            if (ttlMs != NEVER && age > ttlMs) return null
            return store.getString(key)
        }
        val record = privateStore.readCachedEntry(key) ?: return null
        val entry = parse(record) ?: return null
        val age = (nowMs() - entry.writtenAt).coerceAtLeast(0L)
        // 过期的不删：断网时的兜底（[readJsonStale]）还要读它，下次取到新的自然盖掉
        if (ttlMs != NEVER && age > ttlMs) return null
        return entry.json
    }

    override fun writeJson(key: String, json: String) {
        val privateStore = privateStorageFor(key)
        if (privateStore != null) {
            // Write the timestamp and payload in one snapshot. A crash cannot
            // renew an old payload or leave a new payload without an expiry.
            privateStore.writeCachedEntry(key, "${nowMs()}\n$json")
        } else {
            store.putString(key, json)
            store.putString(ageKeyOf(key), nowMs().toString())
        }
        changes.update { it + 1 }
    }

    override fun readJsonStale(key: String): String? {
        val privateStore = privateStorageFor(key) ?: return store.getString(key)
        return privateStore.readCachedEntry(key)?.let(::parse)?.json
    }

    override fun dropJson(key: String) {
        privateStorageFor(key)?.writeCachedEntry(key, null)
        store.withFreshSnapshot {
            timetable?.requireCurrent()
            store.remove(key)
            timetable?.requireCurrent()
            store.remove(ageKeyOf(key))
        }
        changes.update { it + 1 }
    }

    override fun ageMsOfJson(key: String): Long? {
        val privateStore = privateStorageFor(key)
        val writtenAt = if (privateStore != null) privateStore.readCachedEntry(key)?.let(::parse)?.writtenAt
            else store.getString(ageKeyOf(key))?.toLongOrNull()
        return writtenAt?.let { (nowMs() - it).coerceAtLeast(0L) }
    }

    private data class Entry(val writtenAt: Long, val json: String)

    private fun parse(value: String): Entry? {
        val separator = value.indexOf('\n')
        if (separator < 0) return null
        val writtenAt = value.substring(0, separator).toLongOrNull() ?: return null
        return Entry(writtenAt, value.substring(separator + 1))
    }

    private fun privateStorageFor(key: String): PrivateScheduleStorage? =
        timetable?.takeIf { PrivateScheduleStorage.storesCacheKey(key) }

    private fun ageKeyOf(key: String) = "$key$AGE_SUFFIX"

    internal companion object {
        /** 与 `ScheduleCache` 的 `FOREVER` 同值：`ttlMs == Long.MAX_VALUE` 表示永不过期。 */
        private const val NEVER = Long.MAX_VALUE

        /** 原键值缓存的时间戳键后缀。 */
        const val AGE_SUFFIX = "#written_at"
    }
}
