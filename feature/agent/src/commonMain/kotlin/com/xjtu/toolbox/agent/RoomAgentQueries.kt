package com.xjtu.toolbox.agent

import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.emptyroom.*
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.*
import kotlinx.serialization.json.JsonObject

/** 空教室查询结果：文本和卡片来自同一次读取，宿主决定何时展示或发送。 */
data class RoomAgentResult(val text: String, val widget: AgentWidget? = null)

/** 课表视角下「能坐到几点」的统一说法。 */
fun roomStayText(stay: RoomStay): String = if (stay == RoomStay.Unknown) stay.text else "按课表${stay.text}"

/** 楼栋别名、步行排序、状态与课表回退、节次与驻留条件和卡片均由同一份查询生成。 */
class RoomAgentQueries(
    private val timetable: suspend (String, Set<String>, String, Boolean) -> RoomTimetable,
    private val liveSnapshot: suspend (String) -> LiveSnapshot?,
    private val liveUnavailable: suspend () -> String = { "仅提供课表" },
    private val here: suspend () -> Pair<Double, Double>? = { null },
    private val preferredCampus: () -> String? = { null },
    private val profileCampus: () -> String? = { null },
    private val sourcePref: String? = null,
    private val mySeatLine: () -> String = { "" },
    /** 失败原因怎么跟模型说；不给就只说失败。 */
    private val reasonOf: (Exception) -> String? = { null },
) {
    companion object {
        suspend fun query(
            source: EmptyRoomSource, args: JsonObject,
            preferredCampus: String? = null, profileCampus: String? = null,
            now: LocalDateTime = nowOnCampus(),
            mySeatLine: () -> String = { "" },
        ): RoomAgentResult {
            val request = agentRoomRequest(args)
            return RoomAgentQueries(
                timetable = { campus, buildings, date, direct ->
                    RoomTimetable(source.rooms(campus, buildings, date, direct, false) { _, _ -> }, direct)
                },
                liveSnapshot = { campus ->
                    if (RoomSource.LIVE in source.availableSources) source.liveSnapshot(campus, false) else null
                },
                preferredCampus = { preferredCampus }, profileCampus = { profileCampus },
                mySeatLine = mySeatLine,
            ).runQuery(
                args.argStr("campus"), args.argStr("building"), args.argInt("section"), args.argStr("date"),
                request.view, request.sections, request.minimum, args.argStr("from"), now, request.until,
            )
        }
    }

    suspend fun runQuery(
        campus: String?, building: String?, section: Int?, date: String?, view: String,
        sections: List<Int>, minimum: Int, from: String?, now: LocalDateTime = nowOnCampus(),
        until: Int? = null,
    ): RoomAgentResult {
        val call = Call(now)
        val text = call.getEmptyRooms(campus, building, section, date, view, sections, minimum, from, until)
        return RoomAgentResult(text, call.widget)
    }

    private inner class Call(val now: LocalDateTime) {
        var widget: AgentWidget? = null

        /** 有起点、没指定楼时，空教室只查最近的几栋。 */
        private val NEAR_BUILDINGS = 5

        /** 创新港的楼在课表里写作「1-2050」、在楼栋表里是「1号巨构」：纯数字补成后者，其余原样。 */
        private fun roomBuildingKey(name: String): String = if (name.isNotEmpty() && name.all { it.isDigit() }) "${name}号巨构" else name

        /** 经地图别名匹配楼栋：优先精确指向同一地点，若查的是拆分了楼翼的母楼则展开到其各翼。 */
        private fun matchBuildingsByMap(key: String, campus: String, buildings: List<String>): List<String> {
            val place = CampusMaps.find(key, campus)?.second ?: return emptyList()
            val exact = buildings.filter { CampusMaps.find(it, campus)?.second === place }
            if (exact.isNotEmpty()) return exact
            val parent = CampusMaps.parentBuildingOf(place)
            return buildings.filter {
                CampusMaps.find(it, campus)?.second?.let(CampusMaps::parentBuildingOf) == parent
            }
        }

        /** 当前节次的 0 基索引；不在上课时段返回 -1。 */
        private fun currentPeriodIndex(): Int {
            val isSummer = XjtuTime.isSummerTime(now.month.number)
            val nowMinute = now.hour * 60 + now.minute
            val section = (1..11).firstOrNull { s ->
                val ct = XjtuTime.getClassTime(s, isSummer) ?: return@firstOrNull false
                nowMinute in (ct.start.hour * 60 + ct.start.minute)..(ct.end.hour * 60 + ct.end.minute)
            }
            return (section ?: 0) - 1
        }

        /** 正在上的或接下来的那一节（从 0 数）；当天的课都上完了是 11。 */
        private fun nextPeriodIndex(): Int {
            val nowMinute = now.hour * 60 + now.minute
            return XjtuTime.getAllTimes(XjtuTime.isSummerTime(now.month.number))
                .firstOrNull { (_, t) -> nowMinute <= t.end.hour * 60 + t.end.minute }?.first?.minus(1) ?: 11
        }

        /** 模型常写"兴庆""创新港"，补成 [CAMPUS_BUILDINGS] 的键。 */
        private fun normalizeCampus(campus: String?): String {
            val c = campus?.trim().orEmpty()
            if (c.isEmpty()) return "兴庆校区"
            if (c in CAMPUS_BUILDINGS) return c
            return CAMPUS_BUILDINGS.keys.firstOrNull { it.startsWith(c.removeSuffix("校区")) } ?: c
        }

        /**
         * 空闲教室的实时状态版回复。[buildings] 里的楼都不在平台上时返回 null，调用方退回课表数据。
         *
         * 给模型的文字只列空闲的和其它使用的（没排课但有人）；上课中的只给个数。有 [walk] 时近的在前。
         * 卡片同样只放这两类——上课中的教室列出来也进不去。
         */
        private fun liveRoomsReply(
            snap: LiveSnapshot,
            campus: String,
            buildings: List<String>?,
            walk: Map<String, Int> = emptyMap(),
        ): String? {
            fun same(listed: String, key: String): Boolean {
                val wanted = if (key.all { it.isDigit() }) "${key}号巨构" else key
                return listed == wanted || listed.startsWith(wanted) || (wanted.length > 2 && wanted.startsWith(listed))
            }
            val scope = if (buildings == null) snap.rooms else snap.rooms.filter { r -> buildings.any { same(r.building, it) } }
            if (scope.isEmpty()) return null
            fun walkOf(b: String) = walk.entries.firstOrNull { same(b, it.key) }?.value ?: Int.MAX_VALUE

            val time = campusClockText(snap.fetchedAt)
            val free = scope.filter { it.isFree }.sortedBy { walkOf(it.building) }
            val inUse = scope.filter { it.isInUse }.sortedWith(compareBy({ walkOf(it.building) }, { it.people }))
            val inClass = scope.count { it.isInClass }
            val cond = campus + (buildings?.let { " " + it.joinToString("、") } ?: "")

            widget = LiveRoomWidget("$cond · $time 实时", (free + inUse).take(40), snap.fetchedAt)
            fun line(name: String, b: String, tail: String) = buildString {
                append("$name｜$tail")
                walk.entries.firstOrNull { same(b, it.key) }?.let { append("｜步行约 ${it.value} 分钟") }
                append('\n')
            }
            return buildString {
                append("实时状态（$cond，$time）：空闲 ${free.size} 间｜其它使用 ${inUse.size} 间｜上课中 $inClass 间\n")
                append("其它使用 = 课表上没课但平台统计到有人（自习、借用、活动不区分），人数为此刻在场人数；上课中的教室在上课。\n")
                if (free.isNotEmpty()) {
                    append("空闲" + (if (free.size > 15) "（shown: 15/${free.size}）" else "") + "：\n")
                    free.take(15).forEach { append(line(it.name, it.building, "${it.seats} 座")) }
                }
                if (inUse.isNotEmpty()) {
                    append("其它使用" + (if (inUse.size > 8) "（shown: 8/${inUse.size}）" else "") + "：\n")
                    inUse.take(8).forEach { append(line(it.name, it.building, "${it.people} 人/${it.seats} 座")) }
                }
            }.trimEnd()
        }

        suspend fun getEmptyRooms(
            campus: String?, building: String?, section: Int?, date: String?, view: String = "auto",
            sections: List<Int> = emptyList(), minimum: Int = 1, from: String? = null, until: Int? = null,
        ): String {
            return try {
                val targetDate = parseToolDate(date) ?: return ToolReply.badFormat("date", "今天/明天/yyyy-MM-dd")
                val dateStr = targetDate.toString()
                val isToday = targetDate == now.date
                if (view !in setOf("auto", "slots", "status", "both")) return ToolReply.badValue("view", "auto/slots/status/both")
                if (until != null && !isToday) return ToolReply.badValue("date", "今天（until 只看今天）")
                if (until != null && until <= now.hour * 60 + now.minute) return ToolReply.outOfRange("until", "晚于现在")

                // 起点：给了 from 就用它；校区、楼、起点都没给时用此刻位置
                val fromKey = from?.trim()?.takeIf { it.isNotEmpty() }
                val givenCampus = campus?.trim()?.takeIf { it.isNotEmpty() }?.let(::normalizeCampus)
                var originMiss: String? = null
                val origin = when {
                    fromKey != null && fromKey !in CampusMaps.HERE_WORDS ->
                        CampusMaps.originOf(fromKey, givenCampus)
                            ?: CampusMaps.originOf(roomBuildingKey(CampusMaps.buildingOf(fromKey)), givenCampus)
                            ?: return ToolReply.notFound("from", fromKey)
                    fromKey != null || (givenCampus == null && building.isNullOrBlank()) -> {
                        val point = here()
                        if (point == null) { originMiss = "no_location"; null }
                        else CampusMaps.originAt(point.first, point.second) ?: run { originMiss = "off_campus"; null }
                    }
                    else -> null
                }
                val (targetCampus, campusBasis) = when {
                    givenCampus != null -> givenCampus to "given"
                    origin != null -> normalizeCampus(origin.map.campus) to "origin"
                    else -> listOf("preference" to preferredCampus(), "profile" to profileCampus())
                        .firstNotNullOfOrNull { (basis, c) -> c?.let(::normalizeCampus)?.takeIf { it in CAMPUS_BUILDINGS }?.let { it to basis } }
                        ?: ("兴庆校区" to "default")
                }
                val buildings = CAMPUS_BUILDINGS[targetCampus]
                    ?: return ToolReply.notFound("campus", targetCampus, CAMPUS_BUILDINGS.keys)
                val near = origin?.takeIf { normalizeCampus(it.map.campus) == targetCampus }

                // 楼名：先认空教室的叫法，再经地图别名认同一栋楼或同一母楼下的各楼翼（地图叫「中心二楼」，这里叫「中2」）
                val targetBuildings = if (!building.isNullOrBlank()) {
                    val key = roomBuildingKey(CampusMaps.buildingOf(building))
                    buildings.filter { it == key || it.startsWith(key) }.ifEmpty {
                        matchBuildingsByMap(key, targetCampus, buildings)
                    }.ifEmpty { return ToolReply.notFound("building", "$targetCampus $building") }
                } else buildings
                val walk: Map<String, Int> = near?.let { o ->
                    targetBuildings.mapNotNull { b -> CampusMaps.find(b, targetCampus)?.second?.let { b to CampusMaps.walkMinutes(o.place, it) } }.toMap()
                }.orEmpty()
                // 有起点、没指定楼时只查最近的几栋
                val queried = if (building.isNullOrBlank() && walk.isNotEmpty()) {
                    targetBuildings.filter { it in walk }.sortedBy { walk[it] }.take(NEAR_BUILDINGS)
                } else targetBuildings

                val head = buildString {
                    append(near?.let { "origin: ${it.label}" } ?: "origin: none" + (originMiss?.let { "（$it）" } ?: ""))
                    append("; campus: $targetCampus（$campusBasis）")
                    if (building.isNullOrBlank() && walk.isNotEmpty()) append("; buildings: 最近 ${queried.size} 栋")
                    if (isToday) append("; now_section: ${(currentPeriodIndex() + 1).takeIf { it > 0 } ?: "非上课时间"}")
                    append('\n')
                    mySeatLine().takeIf { it.isNotEmpty() }?.let { line ->
                        append(line)
                        if (!line.endsWith('\n')) append('\n')
                    }
                }

                val nowSection = currentPeriodIndex() + 1
                val asksNow = isToday && (section == null || section == nowSection)
                val canQueryLive = isToday && targetCampus in LIVE_CAMPUSES
                val wantsStatus = view in setOf("status", "both")
                val liveScope = if (building.isNullOrBlank() && walk.isEmpty()) null else queried
                val live = when {
                    view != "slots" && canQueryLive && (wantsStatus || asksNow && (sourcePref == null || sourcePref == "live")) ->
                        liveStep(view, targetCampus, liveScope, walk)
                    wantsStatus -> LiveStep(note = "basis: timetable; live: unavailable（该日期或校区没有实时状态）")
                    else -> LiveStep()
                }
                live.reply?.let { return head + it }
                val liveSnapshot = live.snapshot

                val timetable = try {
                    this@RoomAgentQueries.timetable(targetCampus, queried.toSet(), dateStr, sourcePref == "direct")
                } catch (_: NoDataException) {
                    // A missing timetable is distinct from a failed request or a fully booked building.
                    RoomTimetable(emptyList(), direct = false)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e is AccountSwitchedFailure) throw e
                    return ToolReply.failed("get_empty_rooms", "课表查询失败" + reasonOf(e)?.let { "：$it" }.orEmpty() +
                        if (liveSnapshot != null) "；实时状态已取得" else "")
                }
                val basis = head + (live.note?.let { "$it\n" } ?: "")
                val allRooms = timetable.rooms
                if (allRooms.isEmpty()) return basis + ToolReply.empty("empty_rooms_data; date: $dateStr; campus: $targetCampus")

                fun walkOf(r: RoomInfo) = walk[queried.firstOrNull { r.name.startsWith(it) } ?: roomBuildingKey(CampusMaps.buildingOf(r.name))]
                // 课间、午休按下一节算；末节课后没有下一节，谁也不靠前
                val from0 = if (isToday) nextPeriodIndex() else 0
                fun freeRun(r: RoomInfo) = r.status.drop(from0).takeWhile { it == 0 }.size
                val selected = allRooms.freeFor(section, sections, minimum)
                    .filter { until == null || RoomStay.of(it.status, now).lastsUntil(until) }
                    .sortedWith(compareBy<RoomInfo> { walkOf(it) ?: Int.MAX_VALUE }.thenByDescending { freeRun(it) })
                if (selected.isEmpty()) return basis + ToolReply.empty(
                    "empty_rooms; date: $dateStr; campus: $targetCampus" +
                        (building?.let { "; building: $it" } ?: "") +
                        (section?.let { "; section: $it" } ?: "") +
                        (until?.let { "; until: ${minuteOfDayText(it)}" } ?: "")
                )

                val cond = buildString {
                    append(targetCampus)
                    building?.let { append(" $it") }
                    section?.let { append(" 第${it}节") }
                    until?.let { append(" 能坐到${minuteOfDayText(it)}") }
                    append(" $dateStr")
                    if (timetable.direct) append(" · 教务直连")
                }
                widget = RoomWidget(
                    cond, selected,
                    if (isToday) section?.minus(1) ?: currentPeriodIndex() else -1,
                    display = WidgetDisplay(view = if (liveSnapshot != null) "both" else "slots", sections = sections),
                    liveRooms = liveSnapshot?.rooms.orEmpty(), fetchedAt = liveSnapshot?.fetchedAt ?: 0L,
                )
                val shown = selected.take(15)
                buildString {
                    append(basis)
                    if (timetable.skippedBuildings.isNotEmpty()) append("未取得楼栋：${timetable.skippedBuildings.joinToString("、")}\n")
                    append("空教室（$cond，共${selected.size}间")
                    if (selected.size > shown.size) append("；shown: ${shown.size}/${selected.size}")
                    append("）：\n")
                    shown.forEach { r ->
                        val freeSlots = r.status.mapIndexedNotNull { i, s -> if (s == 0) i + 1 else null }
                        append("${r.name}｜${r.size} 座｜空闲节次 ${freeSlots.joinToString(",")}")
                        if (isToday) append("｜${roomStayText(RoomStay.of(r.status, now))}")
                        walkOf(r)?.let { append("｜步行约 $it 分钟") }
                        append('\n')
                    }
                }.trimEnd()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is AccountSwitchedFailure) throw e
                ToolReply.failed("get_empty_rooms", reasonOf(e))
            }
        }

        private suspend fun liveStep(view: String, campus: String, buildings: List<String>?, walk: Map<String, Int>): LiveStep {
            val snap = try {
                liveSnapshot(campus)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is AccountSwitchedFailure) throw e
                return LiveStep(note = "basis: timetable; live: unavailable（${reasonOf(e)?.take(60) ?: "查询失败"}）")
            } ?: return LiveStep(note = "basis: timetable; live: unavailable（${liveUnavailable()}）")
            val reply = liveRoomsReply(snap, campus, buildings, walk)
                ?: return LiveStep(note = "basis: timetable; live: unavailable（实时平台没有${buildings?.joinToString("、") ?: "这些楼"}）")
            return if (view == "both") LiveStep(snapshot = widget as LiveRoomWidget) else LiveStep(reply = reply)
        }

        /** [section] 节空闲（没指定就全天任一节空闲）、[sections] 各节都空、且最长连续空闲不少于 [minimum] 节的教室。 */
        private fun List<RoomInfo>.freeFor(section: Int?, sections: List<Int>, minimum: Int) =
            filter { r ->
                (if (section != null && section in 1..11) r.status.getOrElse(section - 1) { 1 } == 0 else r.status.any { it == 0 }) &&
                    sections.all { r.status.getOrNull(it - 1) == 0 } &&
                    r.status.fold(0 to 0) { (run, longest), status ->
                        val next = if (status == 0) run + 1 else 0
                        next to maxOf(longest, next)
                    }.second >= minimum
            }

        private fun parseToolDate(date: String?): LocalDate? {
            val today = now.date
            return when (date?.trim()?.lowercase()) {
                null, "", "今天", "今日", "today" -> today
                "明天", "tomorrow" -> today.plus(1, DateTimeUnit.DAY)
                else -> runCatching { LocalDate.parse(date.trim()) }.getOrNull()
            }
        }
    }

    /** 实时状态那一步的结果：[reply] 非空就直接作答；否则带着快照、或「为什么没有」的说明去查课表。 */
    private class LiveStep(val reply: String? = null, val snapshot: LiveRoomWidget? = null, val note: String? = null)
}
