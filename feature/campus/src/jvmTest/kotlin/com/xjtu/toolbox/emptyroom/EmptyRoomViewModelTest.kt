package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.demo.DemoEmptyRoomSource
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import kotlin.test.*
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class EmptyRoomViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val prefs = keyValueStore("test_room_fallback_" + System.nanoTime())

    @BeforeTest fun setup() {
        Dispatchers.setMain(dispatcher)
        prefs.putString("empty_room_last_campus", "兴庆校区")
        prefs.putString("empty_room_live_buildings_兴庆校区", "主楼A")
        prefs.putString("empty_room_combined", "1")
    }
    @AfterTest fun finish() {
        Dispatchers.resetMain()
        prefs.clear()
    }

    private class Source : EmptyRoomSource by DemoEmptyRoomSource(Clock.System) {
        override val availableSources = RoomSource.entries.toList()
        val queried = mutableListOf<String>()
        var fail = false
        var cdn = false
        override suspend fun liveSnapshot(campus: String, force: Boolean) =
            LiveSnapshot(campus, listOf("主楼A", "主楼C"), emptyList(), 42)
        override suspend fun rooms(campus: String, buildings: Set<String>, date: String, direct: Boolean,
            force: Boolean, onProgress: (Int, Int) -> Unit): List<RoomInfo> {
            if (fail || (!direct && !cdn)) error("offline")
            queried += buildings.sorted().joinToString()
            return buildings.map { RoomInfo("$it-101", 10, List(11) { 0 }) }
        }
        override fun readStaleRooms(campus: String, buildings: Set<String>, date: String, direct: Boolean) =
            listOf(RoomInfo("缓存", 10, List(11) { 0 })) to 1000L
    }

    @Test fun changingBuildingsReplacesJustTheScopedFallback() {
        val source = Source()
        val vm = EmptyRoomViewModel(source, AccountType.UNDERGRADUATE, prefs)
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("主楼A-101"), vm.liveSchedule.keys)
        vm.setSheetSelected(setOf("主楼C"))
        assertTrue(vm.liveSchedule.isEmpty())
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(setOf("主楼C-101"), vm.liveSchedule.keys)
        assertEquals(listOf("主楼A", "主楼C"), source.queried)
        source.cdn = true
        vm.refresh()
        dispatcher.scheduler.advanceUntilIdle()
        vm.setSheetSelected(setOf("主楼A"))
        dispatcher.scheduler.advanceUntilIdle()
        assertEquals(3, source.queried.size)
        assertEquals(2, vm.liveSchedule.size)
    }

    @Test fun olderCacheUsesItsCampusDateAndPostgraduatesNeverRequestDirect() {
        val source = Source()
        val vm = EmptyRoomViewModel(source, AccountType.POSTGRADUATE, prefs)
        dispatcher.scheduler.advanceUntilIdle()
        assertTrue(source.queried.isEmpty())
        assertFalse(RoomSource.DIRECT in vm.availableSources)
        source.fail = true
        vm.selectSource(RoomSource.CDN)
        dispatcher.scheduler.advanceUntilIdle()
        assertContains(requireNotNull(vm.staleNote), "1970-01-01")
    }
}
