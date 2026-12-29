package com.xjtu.toolbox.library

import com.xjtu.toolbox.library.l10n.LibraryStringsTable

private val FLOOR_NUMBER_REGEX = Regex("""(\d+)floor""")

internal fun LibraryCampus.localizedName(strings: LibraryStringsTable): String = when (this) {
    LibraryCampus.XINGQING -> strings.campusXingqing
    LibraryCampus.YANTA -> strings.campusYanta
    LibraryCampus.INNOVATION -> strings.campusInnovation
}

internal fun LibraryCampus.localizedFloorLabel(floorCode: String, strings: LibraryStringsTable): String {
    val n = FLOOR_NUMBER_REGEX.find(floorCode)?.groupValues?.get(1)?.toIntOrNull()
        ?: return floorCode
    return when (n) {
        1 -> strings.floor1
        2 -> strings.floor2
        3 -> strings.floor3
        4 -> strings.floor4
        else -> strings.floorN(n)
    }
}
