package com.xjtu.toolbox.emptyroom

data class RoomTimetable(val rooms: List<RoomInfo>, val direct: Boolean, val skippedBuildings: List<String> = emptyList())
