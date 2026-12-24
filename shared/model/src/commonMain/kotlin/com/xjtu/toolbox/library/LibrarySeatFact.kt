package com.xjtu.toolbox.library

/**
 * 最近一次查到的「我的预约」里，**桌面卡片要用的那几项**。
 *
 * 为什么必须落盘：智能卡片跑在小组件进程里，而且随时可能被系统在冷进程里拉起 ——
 * 那时既没有内存里的 `MyBookingInfo`，也**绝不能**为了画一行字去登录图书馆站点
 * （见 `SmartWidgetProvider` 类注释）。所以「我约了哪个座、还能点哪几个按钮」
 * 只能取自上一次联网查到、已经写在本机的那一份。
 *
 * 只存**动作名**（`actionUrls.keys`），不存 URL：URL 是学校里一次性的句柄，存了就会过期，
 * 动作键执行时由 `LibraryActionWorker` 现查拿最新的那个（§5.3 的硬要求）。
 *
 * 与 [LibraryStatus] 里那份 `desk_booked_seat` 分开：那个只回答「是不是在座位前扫码约的」，
 * 而卡片要的是座位号、区域、状态、可用动作这一整组。
 */
@kotlinx.serialization.Serializable
data class LibrarySeatFact(
    val seat: String,
    val area: String,
    val status: String,
    /** 最近一次查到的可用动作名（`入馆签到` / `中途离开` / `中途返回` / `取消预约`）。 */
    val actions: List<String>,
    /** 这份事实是什么时候查到的（epoch millis）：卡片据此写「上次查到 HH:mm」。 */
    val at: Long,
) {
    /** 座位事实里有没有这个动作；动作键只能执行这里真有的（§5.3 ⚠️）。 */
    fun has(action: String): Boolean = action in actions

    /** 还占着一个座位（已取消/已完成/已过期这些都不算）。 */
    val active: Boolean get() = seat.isNotBlank() && status !in INACTIVE_BOOKING_STATUSES
}

/** 前台和后台只持久化可显示的事实，动作 URL 始终留在会话内。 */
fun MyBookingInfo?.seatFact(at: Long): LibrarySeatFact? {
    val booking = this ?: return null
    val seat = booking.seatId?.takeIf { it.isNotBlank() } ?: return null
    return LibrarySeatFact(
        seat,
        booking.area.orEmpty(),
        booking.statusText.orEmpty(),
        booking.actionUrls.keys.toList(),
        at,
    )
}
