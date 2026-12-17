package com.xjtu.toolbox.library

import io.ktor.http.*

/** 只提取座位标识，不打开扫码得到的地址。 */
fun parseLibrarySeatQr(text: String): LibrarySeatQr? {
    val raw = text.trim()
    if (!raw.startsWith("https://", true) && !raw.startsWith("http://", true)) return null
    val url = runCatching { Url(raw) }.getOrNull() ?: return null
    if (!url.host.equals(LIBRARY_HOST, ignoreCase = true) || url.user != null || url.password != null) return null
    if (url.segments.firstOrNull { it.isNotEmpty() } != "qavail") return null
    val seat = url.parameters["seat"]?.trim() ?: return null
    val sp = url.parameters["sp"]?.trim() ?: return null
    if (!SAFE_SEAT_VALUE.matches(seat) || !SAFE_SEAT_VALUE.matches(sp)) return null
    return LibrarySeatQr(seat, sp)
}

fun LibrarySeatQr.focusTarget() = LibraryFocus.Target(LibraryQrArea.campusOf(areaCode).id, areaCode, seat)

private const val LIBRARY_HOST = "rg.lib.xjtu.edu.cn"

/** 只放行字母数字，座位号和区域码会原样拼进预约地址。 */
private val SAFE_SEAT_VALUE = Regex("[A-Za-z0-9_-]{1,32}")

/** Never follow the scanned URL, even if a caller constructed the identifiers directly. */
fun LibrarySeatQr.availabilityPath(): String {
    require(SAFE_SEAT_VALUE.matches(seat) && SAFE_SEAT_VALUE.matches(areaCode))
    return "/qavail/?seat=$seat&sp=$areaCode"
}
