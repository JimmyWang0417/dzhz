package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.platform.synchronizedBlock
import kotlin.time.Clock

/** 只在内存里的缓存，给不往本机写教室数据的端用；跟着数据源走，换账号就没了。 */
internal class MemoryRoomStore(
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) : EmptyRoomStore {
    private class Entry(val value: Any, val at: Long)

    private val guard = Any()
    private val entries = LinkedHashMap<String, Entry>()

    private fun put(key: String, value: Any) = synchronizedBlock(guard) {
        entries.remove(key)
        entries[key] = Entry(value, now())
        if (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        Unit
    }

    private fun entry(key: String): Entry? = synchronizedBlock(guard) { entries[key] }

    private fun fresh(key: String, maxAgeDays: Int): Any? =
        entry(key)?.takeIf { now() - it.at in 0L until maxAgeDays * DAY_MS }?.value

    override fun readJson(key: String, maxAgeDays: Int): String? = fresh(key, maxAgeDays) as? String
    override fun writeJson(key: String, json: String) = put(key, json)
    override fun readJsonAnyAge(key: String): String? = entry(key)?.value as? String
    override fun savedAt(key: String): Long = entry(key)?.at ?: 0L

    @Suppress("UNCHECKED_CAST")
    override fun readRoomList(key: String, maxAgeDays: Int): List<RoomInfo>? = fresh(key, maxAgeDays) as? List<RoomInfo>

    @Suppress("UNCHECKED_CAST")
    override fun readRoomListStale(key: String): List<RoomInfo>? = entry(key)?.value as? List<RoomInfo>
    override fun writeRoomList(key: String, rooms: List<RoomInfo>) = put(key, rooms)

    @Suppress("UNCHECKED_CAST")
    override fun readCodeMap(key: String, maxAgeDays: Int): Map<String, String>? = fresh(key, maxAgeDays) as? Map<String, String>
    override fun writeCodeMap(key: String, data: Map<String, String>) = put(key, data)

    private companion object {
        const val MAX_ENTRIES = 48
        const val DAY_MS = 86_400_000L
    }
}
