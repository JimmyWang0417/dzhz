package com.xjtu.toolbox.emptyroom

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.runBlocking

/** 公开日课表的缓存与兜底，各端共用这一份。 */
class RoomCdnTest {
    private val buildings = setOf("主楼")
    private fun table(campus: String, room: String) = """{"$campus":{"主楼":{"$room":{"size":48,"status":[0,1]}}}}"""

    private class Store : EmptyRoomStore {
        val json = mutableMapOf<String, String>()
        var expired = false
        override fun readJson(key: String, maxAgeDays: Int) = json[key].takeUnless { expired }
        override fun writeJson(key: String, json: String) { this.json[key] = json }
        override fun readJsonAnyAge(key: String) = json[key]
        override fun savedAt(key: String) = if (key in json) 7L else 0L
        override fun readRoomList(key: String, maxAgeDays: Int): List<RoomInfo>? = null
        override fun readRoomListStale(key: String): List<RoomInfo>? = null
        override fun writeRoomList(key: String, rooms: List<RoomInfo>) = Unit
        override fun readCodeMap(key: String, maxAgeDays: Int): Map<String, String>? = null
        override fun writeCodeMap(key: String, data: Map<String, String>) = Unit
    }

    private suspend fun EmptyRoomSource.names(campus: String, date: String, force: Boolean = false) =
        rooms(campus, buildings, date, direct = false, force = force) { _, _ -> }.map { it.name }

    @Test
    fun `刷新失败、表是空的或缺这个校区时，原来存着的不动`() = runBlocking {
        val store = Store()
        var response = RoomResponse(200, table("甲校区", "101"))
        val source = CdnRoomSource(store) { response }
        val date = source.availableDates().first()
        assertEquals(listOf("101"), source.names("甲校区", date))
        val saved = store.json.toMap()

        for (bad in listOf(RoomResponse(503, ""), RoomResponse(404, ""), RoomResponse(200, "{}"), RoomResponse(200, table("乙校区", "201")))) {
            response = bad
            assertFails { source.names("甲校区", date, force = true) }
            assertEquals(saved, store.json)
            assertEquals(listOf("101"), source.readStaleRooms("甲校区", buildings, date, direct = false)?.first?.map { it.name })
        }
        // 手上没有这一天的表时，缺校区的也收下，别的校区能用
        val fresh = CdnRoomSource(Store()) { RoomResponse(200, table("乙校区", "201")) }
        assertFailsWith<NoDataException> { fresh.names("甲校区", date) }
        assertEquals(listOf("201"), fresh.names("乙校区", date))

        response = RoomResponse(200, table("甲校区", "102"))
        assertEquals(listOf("102"), source.names("甲校区", date, force = true))
    }

    @Test
    fun `重开应用后断网，过期的那份也拿得出来，并带着存下的时刻`() = runBlocking {
        val store = Store()
        val date = CdnRoomSource(store) { RoomResponse(200, table("甲校区", "101")) }.run {
            availableDates().first().also { names("甲校区", it) }
        }
        store.expired = true
        val offline = CdnRoomSource(store) { RoomResponse(503, "") }
        assertFailsWith<RuntimeException> { offline.names("甲校区", date) }
        val stale = offline.readStaleRooms("甲校区", buildings, date, direct = false)
        assertEquals(listOf("101") to 7L, stale?.let { (rooms, at) -> rooms.map { it.name } to at })
        assertNull(offline.readStaleRooms("乙校区", buildings, date, direct = false))
    }
}
