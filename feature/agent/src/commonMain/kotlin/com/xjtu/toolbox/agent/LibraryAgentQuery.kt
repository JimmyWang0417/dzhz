package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.library.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/** 查询仅接收读接口。区域编号取自本次楼层响应，不允许模型指定操作 URL。 */
class LibraryAgentQuery(
    private val floorAreas: suspend (String) -> Map<String, String>,
    private val areaStats: () -> Map<String, AreaStats>,
    private val fallbackAreas: Map<String, String>,
    private val seats: suspend (String) -> SeatResult,
    private val plan: suspend (String) -> Pair<String, SeatLayout>? = { null },
) {
    companion object {
        fun bookingText(b: MyBookingInfo?) = if (b == null) ToolReply.empty("library_booking") else buildString {
            append("当前图书馆预约：座位 ${b.seatId ?: "?"}")
            b.area?.let { append("，$it") }
            b.statusText?.let { append("，状态：$it") }
        }

        fun bookingSummary(b: MyBookingInfo?) = b?.let {
            listOfNotNull(it.area, it.seatId?.let { id -> "座位 $id" }, it.statusText).joinToString(" · ")
        } ?: "当前没有预约"

        fun matchCampus(arg: String) = LibraryCampus.entries.firstOrNull {
            arg.contains(it.displayName) || it.displayName.contains(arg)
        }
    }

    private suspend fun <T> optional(read: suspend () -> T): T? {
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
        return try {
            read()
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            null
        }
    }

    suspend fun readOnly(
        args: JsonObject, current: LibraryCampus?, booking: Result<MyBookingInfo?>,
    ): ScheduleAgentResult {
        val reservation = booking.fold(::bookingText) {
            if (it is CancellationException || it is AccountSwitchedFailure || it is SessionExpiredFailure) throw it
            ToolReply.failed("get_library.booking", null)
        }
        fun message(reason: String) = ScheduleAgentResult("$reservation\n\n$reason")
        val arg = args.argStr("campus")?.trim()?.takeIf { it.isNotEmpty() }
        val requested = arg?.let { matchCampus(it) ?: return message(ToolReply.notFound("campus", it, LibraryCampus.entries.map { c -> c.displayName })) }
        if (current == null) return message(ToolReply.failed("get_library.campus", "未能确认当前校区"))
        if (requested != null && requested != current) {
            return message("当前为${current.displayName}校区，未查询${requested.displayName}。请先在图书馆页面切换校区。")
        }
        val result = inCampus(current, args.argStr("area"), booking.getOrNull()?.let(::bookingSummary))
        return result.copy(text = "$reservation\n\n${result.text}")
    }

    suspend fun inCampus(campus: LibraryCampus, area: String?, booking: String?): ScheduleAgentResult {
        var widget: LibraryWidget? = null
        val reply = describe(campus, area) { widget = it.copy(booking = booking) }
        checkSessionGuard()
        return ScheduleAgentResult(reply, widget)
    }

    private suspend fun describe(campus: LibraryCampus, area: String?, present: (LibraryWidget) -> Unit): String {
        // 区域按校区各不相同，不能拿兴庆那张写死的表当全集（issue #42）。逐层现拉，
        // 顺带收集每层 scount 里的空座统计，列区域时一并给出，方便直接推荐。
        val discovered = linkedMapOf<String, String>()   // 中文名 → 区域码
        val stats = mutableMapOf<String, AreaStats>()
        campus.floorCodes.forEach { floorCode ->
            optional { floorAreas(floorCode) }?.let { areas ->
                areas.forEach { (code, name) -> discovered[name] = code }
                stats += areaStats().filterKeys { it in areas }
            }
        }
        val areaMap = discovered.ifEmpty { if (campus == LibraryCampus.XINGQING) fallbackAreas else emptyMap() }
        if (areaMap.isEmpty()) return ToolReply.failed("get_library.seats", "未能读取${campus.displayName}校区的区域列表")
        val where = "${campus.displayName}校区"
        if (area.isNullOrBlank()) {
            present(LibraryWidget(
                campusId = campus.id, campusName = campus.displayName, areaName = "图书馆空座",
                display = WidgetDisplay(view = "summary"),
                areas = areaMap.map { (name, code) -> LibraryAreaRef(code, name, stats[code]?.available, stats[code]?.total) },
            ))
            val lines = areaMap.entries.map { (name, code) ->
                val s = stats[code]
                when {
                    s == null -> "- $name"
                    !s.isOpen -> "- $name：未开放"
                    else -> "- $name：空闲 ${s.available} / ${s.total}"
                }
            }
            return "$where 图书馆各区域（按楼层）：\n" + lines.joinToString("\n")
        }
        val entry = areaMap.entries.firstOrNull {
            it.key == area || it.key.contains(area) || area.contains(it.key)
        } ?: return ToolReply.notFound("area", area, areaMap.keys)
        return when (val r = seats(entry.value)) {
            is SeatResult.Success -> {
                val free = r.seats.filter { it.available }
                // 平面图卡片：坐标这一枪失败不影响文字答复
                optional { plan(entry.value) }?.let { (imageName, layout) ->
                    if (layout.seats.isNotEmpty()) present(LibraryWidget(
                        campusId = campus.id, campusName = campus.displayName,
                        areaCode = entry.value, areaName = entry.key, imageName = imageName, seats = layout.seats,
                    ))
                }
                buildString {
                    append("$where ${entry.key}：空闲 ${free.size} / 共 ${r.seats.size} 座")
                    if (free.isNotEmpty()) append("\n空闲座位（节选）：" + free.take(20).joinToString("、") { it.seatId })
                }
            }
            is SeatResult.AuthError -> "登录失效：图书馆"
            is SeatResult.Error -> ToolReply.failed("get_library.seats", null)
        }
    }
}
