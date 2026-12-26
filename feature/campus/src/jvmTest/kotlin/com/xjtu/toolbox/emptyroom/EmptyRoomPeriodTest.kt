package com.xjtu.toolbox.emptyroom

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class EmptyRoomPeriodTest {
    @Test
    fun onlyKnownPeriodsCanBeFree() {
        val room = RoomInfo("主楼A-101", 90, listOf(0))
        assertTrue(room.isFreeDuring(1, 1))
        assertFalse(room.isFreeDuring(1, 2))
        assertFalse(room.isFreeDuring(11, 11))
        assertFalse(RoomInfo("主楼A-102", 90, emptyList()).isFreeDuring(1, 1))
    }

    @Test
    fun everyRequestedPeriodMustBeFree() {
        val room = RoomInfo("主楼A-101", 90, List(11) { if (it == 8) 1 else 0 })
        assertTrue(room.isFreeDuring(10, 11))
        assertFalse(room.isFreeDuring(8, 10))
        assertFalse(room.isFreeDuring(10, 9))
        assertFalse(room.isFreeDuring(0, 1))
    }
}
