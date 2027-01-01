package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.AutoQuietPolicy
import com.xjtu.toolbox.notification.BulletinQuietPreferences
import com.xjtu.toolbox.notification.todayScheduleItems
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.widget.*
import com.xjtu.toolbox.widget.smart.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.serialization.json.*
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val DESK_CONFIRMED_AT = com.xjtu.toolbox.notification.LibraryReminderWork.DESK_CONFIRMED_AT
private val SMART_MEALS = listOf(
    6 * 60 + 30 to 9 * 60,
    11 * 60 to 13 * 60 + 30,
    17 * 60 to 19 * 60 + 30,
)

internal fun smartPrefs(owner: String) = keyValueStore("widget_smart" + AccountContext.scheduleSuffix(owner))
internal fun clearSmartCard(owner: String) = smartPrefs(owner).clear()

// The launcher never opens the credential table to resolve the attendance cache partition.
internal fun publishAttendancePartition(owner: String, type: AccountType) {
    val prefs = smartPrefs(owner)
    prefs.withFreshSnapshot {
        if (prefs.getString("type") != type.name) prefs.putString("type", type.name)
    }
}

internal fun updateSeatCard(owner: String?, booking: MyBookingInfo?, expectedSeat: LibrarySeatFact? = null): LibraryRegistration? {
    if (owner == null) return null
    val plan = runCatching {
        observeLibraryReminders(owner, booking, expectedSeat)
    }.getOrNull()
    Host.post("updateForms", "SmartCard")
    return plan
}

internal fun confirmQuietSeatAtDesk(owner: String?, booking: MyBookingInfo, confirmedAtMs: Long) {
    if (owner == null || booking.area.isNullOrBlank()) return
    runCatching {
        val prefs = smartPrefs(owner)
        prefs.withFreshSnapshot {
            val seat = decodeSeat(prefs.getString("seat")) ?: return@withFreshSnapshot
            if (seat.seat != booking.seatId || seat.area != booking.area || seat.status != "已预约") {
                return@withFreshSnapshot
            }
            val previousAt = prefs.getString(DESK_CONFIRMED_AT)?.toLongOrNull()
            if (confirmedAtMs <= seat.at && (previousAt == null || confirmedAtMs > previousAt)) {
                prefs.putString(DESK_CONFIRMED_AT, confirmedAtMs.toString())
            }
        }
    }
}

internal fun loadLibraryTimer(owner: String?): LibraryBookingTimer? {
    if (owner.isNullOrBlank()) return null
    return runCatching {
        val prefs = smartPrefs(owner)
        val raw = prefs.withFreshSnapshot { prefs.getString("timer") } ?: return@runCatching null
        val obj = Json.parseToJsonElement(raw).jsonObject
        val seatId = obj["seatId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return@runCatching null
        val kindName = obj["kind"]?.jsonPrimitive?.contentOrNull ?: return@runCatching null
        val kind = LibraryCountdownKind.entries.firstOrNull { it.name == kindName } ?: return@runCatching null
        val observedAt = obj["observedAt"]?.jsonPrimitive?.longOrNull ?: return@runCatching null
        val deadline = obj["deadline"]?.jsonPrimitive?.longOrNull
        val area = obj["area"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val leaveMinutes = obj["leaveMinutes"]?.jsonPrimitive?.longOrNull?.takeIf { it == 30L || it == 60L }
        LibraryBookingTimer(
            seatId = seatId, area = area, kind = kind, deadlineEpochMs = deadline,
            observedAtEpochMs = observedAt, leaveMinutes = leaveMinutes,
        )
    }.getOrNull()
}

internal fun saveLibraryTimer(owner: String?, timer: LibraryBookingTimer?) {
    if (owner.isNullOrBlank()) return
    runCatching {
        val prefs = smartPrefs(owner)
        prefs.withFreshSnapshot {
            if (timer == null) {
                prefs.remove("timer")
            } else {
                val encoded = buildJsonObject {
                    put("seatId", timer.seatId)
                    timer.area?.let { put("area", it) }
                    put("kind", timer.kind.name)
                    timer.deadlineEpochMs?.let { put("deadline", it) }
                    timer.leaveMinutes?.let { put("leaveMinutes", it) }
                    put("observedAt", timer.observedAtEpochMs)
                }.toString()
                prefs.putString("timer", encoded)
            }
        }
    }
    Host.post("updateForms", "SmartCard")
}

private fun nextSmartRefreshAt(nowMs: Long, facts: SmartFacts): Long {
    val today = campusDateTimeOf(nowMs).date
    val dayStartMs = campusEpochMsOf(LocalDateTime(today, LocalTime(0, 0)))
    val midnightMs = campusEpochMsOf(LocalDateTime(today.plus(1, DateTimeUnit.DAY), LocalTime(0, 0)))
    val minuteBoundaries = buildList {
        facts.courses.forEach {
            add(it.startMinute - SmartArbiter.NEXT_CLASS_HORIZON_MIN)
            add(it.startMinute - SmartArbiter.CLASS_LEAD_MIN)
            add(it.startMinute)
            add(SmartArbiter.attendanceEndMinute(it))
            add(it.endMinute)
        }
        SMART_MEALS.forEach { (start, end) -> add(start); add(end) }
    }.map { dayStartMs + it * 60_000L }
    val todoBoundaries = facts.todos.flatMap { todo ->
        if (todo.expiresAt <= 0L) emptyList()
        else listOf(
            todo.expiresAt - SmartArbiter.TODO_P1_MIN * 60_000L,
            todo.expiresAt - SmartArbiter.TODO_P0_MIN * 60_000L,
            todo.expiresAt,
        )
    }
    val seatBoundary = facts.studySeat?.untilMinute?.takeIf { it in 0..1439 }?.let {
        listOf(dayStartMs + it * 60_000L)
    }.orEmpty()
    return (minuteBoundaries + todoBoundaries + seatBoundary + midnightMs)
        .filter { it > nowMs }
        .minOrNull() ?: midnightMs
}

private fun facts(owner: String?, at: Long, calendar: FormCalendar? = null): SmartFacts {
    val now = campusDateTimeOf(at)
    val (termCode, base) = launcherTerm(owner, at)
    val term = if (calendar != null) base?.copy(
        calendar = calendar.events(owner, termCode, base, now.date, ScheduleCards.LOOKAHEAD_DAYS.toInt() + 3),
    ) else base
    val today = term?.coursesOn(now.date, includeExams = false).orEmpty()
    val card = owner?.let { BalanceCardStore(it).current(now.date) }
    val identity = if (owner != null) {
        val prefs = smartPrefs(owner)
        val type = prefs.withFreshSnapshot { prefs.getString("type") }
        AccountType.entries.firstOrNull { it.name == type }?.let {
            com.xjtu.toolbox.attendance.AttendanceOwner(owner, it == AccountType.POSTGRADUATE)
        }
    } else null
    val attendance = if (owner != null && termCode != null && identity != null) runCatching {
        AttendanceRecordStore.loadForWidget(identity.postgraduate, termCode, owner)
            ?.let { shard -> attendanceMarksOf(shard.records) }
    }.getOrNull() else null
    val reading = identity?.let { runCatching { AttendanceRecordStore.swipeForWidget(it, at) }.getOrNull() }
    val seat = owner?.let {
        val prefs = smartPrefs(it)
        prefs.withFreshSnapshot { prefs.getString("seat") }?.let { raw ->
            runCatching { Json.decodeFromString<LibrarySeatFact>(raw) }.getOrNull()
        }
    }
    val studySeat = owner?.let {
        runCatching { com.xjtu.toolbox.emptyroom.StudySeatStore.current(it, now) }.getOrNull()
    }
    return SmartFacts(
        nowMinute = now.hour * 60 + now.minute, nowMs = at, date = now.date.toString(),
        courses = today, attendance = attendance, todos = pendingForLauncher(owner, at),
        swipe = reading?.swipe(),
        exam = term?.let { ExamCountdown.next(it.exams, now) },
        holiday = term?.holidays?.get(now.date), scheduleSynced = term != null,
        scheduleDiff = runCatching { com.xjtu.toolbox.schedule.ScheduleDiff.pendingForWidget(owner) }.getOrNull(),
        nextClass = ScheduleCards.nextForSmartCard(term, now.date, today),
        studySeat = studySeat,
    ).withCachedStatus(
        checkedAt = reading?.checkedAt,
        card = card,
        seat = seat,
        hasNotices = NoticeWatchBinding.state.card().entries.isNotEmpty(),
    )
}

private fun routeRef(owner: String?, route: AppRoute): String =
    casSha256(Json.encodeToString(listOf(owner, route.id)).encodeToByteArray()).toHexString()

internal fun smartTarget(owner: String?, ref: String): AppRoute {
    val card = SmartArbiter.card(facts(owner, Clock.System.now().toEpochMilliseconds()))
    return card.blocks.asSequence().flatMap { block ->
        sequenceOf(block.route) + block.keys.filterIsInstance<NavKey>().asSequence().map { it.route }
    }.firstOrNull { routeRef(owner, it) == ref } ?: AppRoute.Main
}

internal fun smartForm(name: String, calendar: FormCalendar = FormCalendar()): JsonObject {
    val fields = name.split(':')
    val id = fields[1]
    require(id.matches(Regex("[0-9]{1,24}")))
    val sizes = keyValueStore("launcher_dimensions")
    if (fields[2] == "removeForm") {
        sizes.withFreshSnapshot { sizes.remove(id) }
        return buildJsonObject {}
    }
    val (width, height) = sizes.withFreshSnapshot {
        val w = fields[2].toInt()
        val h = fields[3].toInt()
        if (w in 1..2000 && h in 1..2000) sizes.putString(id, "$w:$h")
        val saved = sizes.getString(id)?.split(':')
        (saved?.getOrNull(0)?.toIntOrNull() ?: SmartLayout.DEFAULT_WIDTH_DP) to
            (saved?.getOrNull(1)?.toIntOrNull() ?: SmartLayout.DEFAULT_HEIGHT_DP)
    }
    val store = AccountStore()
    val owner = store.activeAccountId()
    val now = Clock.System.now().toEpochMilliseconds()
    val data = facts(owner, now, calendar)
    val plan = SmartLayout.plan(SmartArbiter.card(data), SmartLayout.formOf(width), height, width)
    check(owner == store.activeAccountId())
    return buildJsonObject {
        put("hint", plan.hint.orEmpty())
        put("wide", plan.form == SmartLayout.Form.WIDE)
        put("nextChangeMs", nextSmartRefreshAt(now, data) - now)
        putJsonArray("blocks") {
            plan.blocks.forEach { line ->
                val block = line.block
                addJsonObject {
                    put("title", block.title)
                    put("lead", block.label.orEmpty())
                    put("status", block.statusLine.orEmpty())
                    put("detail", if (line.details > 0) block.detail.orEmpty() else "")
                    put("detail2", if (line.details > 1) block.detail2.orEmpty() else "")
                    put("ref", routeRef(owner, block.route))
                    putJsonArray("actions") {
                        block.keys.filterIsInstance<NavKey>().forEach { key ->
                            addJsonObject {
                                put("title", key.label)
                                put("ref", routeRef(owner, key.route))
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun bulletinQuietEnabled(): Boolean = BulletinQuietPreferences().enabled

internal val bulletinQuietChanges by lazy { MutableStateFlow(bulletinQuietEnabled()) }

internal fun setBulletinQuietEnabled(enabled: Boolean) {
    BulletinQuietPreferences().enabled = enabled
    bulletinQuietChanges.value = enabled
}

private fun decodeSeat(raw: String?): LibrarySeatFact? =
    raw?.let { runCatching { Json.decodeFromString<LibrarySeatFact>(it) }.getOrNull() }

internal fun quietForBulletin(owner: String?, important: Boolean): Long? {
    if (owner.isNullOrEmpty() || important || !bulletinQuietEnabled()) return null
    val now = Clock.System.now()
    val items = runCatching {
        val (agenda, cache) = launcherAgenda(owner)
        agenda?.let {
            val holidays = HolidayCalendar { null }.peekCached(cache).keys
            // A custom event's margin can extend into the adjacent campus day.
            listOf(now - 1.days, now, now + 1.days).flatMap { day ->
                todayScheduleItems(it.courses, it.start, day, holidays)
            }
        }.orEmpty()
    }.getOrDefault(emptyList())
    val (seat, desk) = runCatching {
        val prefs = smartPrefs(owner)
        prefs.withFreshSnapshot {
            val fact = decodeSeat(prefs.getString("seat"))
            val confirmedAt = AutoQuietPolicy.libraryConfirmedAt(fact, prefs.getString(DESK_CONFIRMED_AT)?.toLongOrNull())
            val confirmedSeat = if (confirmedAt != null) fact?.copy(at = confirmedAt) else null
            confirmedSeat to (confirmedSeat?.status == "已预约")
        }
    }.getOrDefault(null to false)
    val nowMs = now.toEpochMilliseconds()
    val scheduleUntil = items.asSequence()
        .filter { nowMs >= it.startAt - AutoQuietPolicy.SCHEDULE_MARGIN_MS && nowMs < it.endAt + AutoQuietPolicy.SCHEDULE_MARGIN_MS }
        .maxOfOrNull { it.endAt + AutoQuietPolicy.SCHEDULE_MARGIN_MS }
    return AutoQuietPolicy.bulletinUntil(bulletinQuietEnabled(), important,
        nowMs, scheduleUntil, seat, desk)
}

internal data class QuietSeatRefresh(val at: Long, val seat: LibrarySeatFact)

/** Claim an attempt before fetching, so lifecycle restarts don't reset the retry interval. */
internal fun claimQuietSeatRefresh(owner: String, now: Instant): QuietSeatRefresh? {
    val prefs = smartPrefs(owner)
    val nowMs = now.toEpochMilliseconds()
    return prefs.withFreshSnapshot {
        val seat = decodeSeat(prefs.getString("seat"))
        if (seat == null) return@withFreshSnapshot null
        val confirmedAt = AutoQuietPolicy.libraryConfirmedAt(seat, prefs.getString(DESK_CONFIRMED_AT)?.toLongOrNull())
            ?: return@withFreshSnapshot null
        val key = "quiet_seat_attempt"
        val at = AutoQuietPolicy.libraryRefreshAt(nowMs, confirmedAt, prefs.getString(key)?.toLongOrNull())
            ?: return@withFreshSnapshot null
        if (at <= nowMs) prefs.putString(key, nowMs.toString())
        QuietSeatRefresh(at, seat)
    }
}
