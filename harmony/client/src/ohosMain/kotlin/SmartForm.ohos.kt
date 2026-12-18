package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.library.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.widget.*
import com.xjtu.toolbox.widget.smart.*
import kotlinx.serialization.json.*
import kotlin.time.Clock

private fun smartPrefs(owner: String) = keyValueStore("widget_smart" + AccountContext.scheduleSuffix(owner))
internal fun clearSmartCard(owner: String) = smartPrefs(owner).clear()

// The launcher never opens the credential table to resolve the attendance cache partition.
internal fun publishAttendancePartition(owner: String, type: AccountType) {
    val prefs = smartPrefs(owner)
    prefs.withFreshSnapshot {
        if (prefs.getString("type") != type.name) prefs.putString("type", type.name)
    }
}

internal fun updateSeatCard(owner: String?, booking: MyBookingInfo?) {
    if (owner == null) return
    runCatching {
        val fact = booking?.seatId?.takeIf { it.isNotBlank() }?.let {
            LibrarySeatFact(it, booking.area.orEmpty(), booking.statusText.orEmpty(),
                booking.actionUrls.keys.toList(), Clock.System.now().toEpochMilliseconds())
        }
        smartPrefs(owner).putString("seat", fact?.let { Json.encodeToString(it) })
    }
    Host.post("updateForms", "SmartCard")
}

private fun facts(owner: String?, at: Long): SmartFacts {
    val now = campusDateTimeOf(at)
    val (termCode, term) = launcherTerm(owner, at)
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
    return SmartFacts(
        nowMinute = now.hour * 60 + now.minute, nowMs = at, date = now.date.toString(),
        courses = today, attendance = attendance, todos = pendingForLauncher(owner, at),
        balance = card?.balance?.takeIf { it >= 0f }?.let { BalanceCard.money(it) },
        balanceClock = card?.takeIf { it.cacheTime > 0 }?.updated,
        todaySpend = card?.todaySpend?.takeIf { it > 0f }?.let { BalanceCard.money(it) },
        swipe = reading?.swipe(), lastCheckAtMs = reading?.checkedAt,
        checkedAgoMin = reading?.checkedAt?.let { ((at - it) / 60_000L).toInt() },
        checkedAtClock = reading?.checkedAt?.let { com.xjtu.toolbox.util.campusClockText(it) },
        library = seat?.takeIf { it.active }, exam = term?.let { ExamCountdown.next(it.exams, now) },
        holiday = term?.holidays?.get(now.date), scheduleSynced = term != null,
        scheduleDiff = runCatching { com.xjtu.toolbox.schedule.ScheduleDiff.pendingForWidget(owner) }.getOrNull(),
        nextClass = ScheduleCards.nextForSmartCard(term, now.date, today),
        notice = if (NoticeWatchBinding.state.card().entries.isNotEmpty()) "教务 · 新通知" else null,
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

internal fun smartForm(name: String): JsonObject {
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
    val data = facts(owner, now)
    val plan = SmartLayout.plan(SmartArbiter.card(data), SmartLayout.formOf(width), height, width)
    check(owner == store.activeAccountId())
    return buildJsonObject {
        put("hint", plan.hint.orEmpty())
        put("wide", plan.form == SmartLayout.Form.WIDE)
        put("nextChangeMs", ScheduleCards.nextRefreshAt(campusDateTimeOf(now), data.courses) - now)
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
