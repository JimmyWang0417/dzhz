package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.widget.*
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.auth.casSha256
import kotlinx.serialization.json.*

private fun browseStore(owner: String?) = keyValueStore("widget_browse" + AccountContext.scheduleSuffix(owner))

internal fun clearScheduleBrowse(owner: String) = browseStore(owner).clear()

private fun JsonObjectBuilder.column(prefix: String, courses: List<WidgetCourse>, empty: EmptyState, compact: Boolean = false) {
    put(prefix + "Title", empty.title)
    put(prefix + "Detail", empty.detail)
    putJsonArray(prefix + "Rows") {
        courses.forEach { row ->
            addJsonObject {
                val (title, detail) = row.labels(compact)
                put("title", title.take(190))
                put("detail", detail.take(120))
                put("done", row.done)
                put("accent", "#" + row.color.toUInt().toString(16).padStart(8, '0'))
            }
        }
    }
}

// Synchronous FormKit binding. The only suspend call reads a local KeyValueCustomCourseStore.
internal fun launcherAgenda(owner: String?): Pair<TermAgenda?, KeyValueScheduleCacheStore> {
    val files = PrivateScheduleStorage(owner) { true }
    files.reloadExternal()
    val cache = KeyValueScheduleCacheStore(FileStore(), timetable = files)
    val agenda = runBlocking { TermAgenda.load(cache, files.customCourses, owner, rememberCourseNames = false) }
    return agenda to cache
}

internal fun launcherTerm(owner: String?, at: Long): Pair<String?, ScheduleCards.TermSchedule?> {
    val now = campusDateTimeOf(at)
    val (agenda, cache) = launcherAgenda(owner)
    val term = agenda?.takeIf { it.synced }?.let {
        val colors = CourseColors.forWidget(owner, termCourseColorNames(it.courses))
        ScheduleCards.TermSchedule(now, { key -> colors.colorOf(key).toArgb() }, it.courses, it.start,
            HolidayCalendar { null }.peekCached(cache), ScheduleCache.readExams(cache, it.termCode).orEmpty(),
            showExamPlace = ScheduleCards.showExamPlace(), totalWeeks = it.totalWeeks)
    }
    return agenda?.termCode to term
}

// CalendarKit is asynchronous, but FormKit requires a synchronous initial snapshot.
// Only the host receives the query. No calendar rows or account identifiers go to disk.
internal class FormCalendar(private val reply: JsonObject? = null) {
    private var query: String? = null
    private var token: String? = null

    fun events(owner: String?, code: String?, term: ScheduleCards.TermSchedule?, from: LocalDate, days: Int): List<SystemCalendarEvent> {
        if (term == null || code == null || owner.isNullOrEmpty()) return emptyList()
        val prefs = keyValueStore("system_calendar")
        val selected = prefs.withFreshSnapshot {
            val options = SystemCalendarPreferences(prefs)
            if (options.enabled && options.showInWidget) options.selectedCalendars.sorted().toSet() else null
        } ?: return emptyList()
        val namespace = CalendarSyncIds.knownNamespace(owner)
        if (namespace == null && selected.isEmpty()) return emptyList()
        val (start, end) = SystemCalendarRules.queryWindow(from, days)
        val window = Json.encodeToString(PhoneCalendar.CalendarWindow(
            start.toEpochMilliseconds(), end.toEpochMilliseconds(), selected, namespace,
        ))
        val key = casSha256(Json.encodeToString(listOf(owner, code, window)).encodeToByteArray()).toHexString()
        if (reply == null) {
            query = window
            token = key
            return emptyList()
        }
        if (reply["token"]?.jsonPrimitive?.content != key) return emptyList()
        val events = PhoneCalendar.decodeEvents(reply["rows"]?.jsonPrimitive?.content)
        if (events.isEmpty()) return events
        val files = PrivateScheduleStorage(owner) { true }
        files.reloadExternal()
        val saved = runBlocking { files.customCourses.getByTerm(owner, code) }
        return events.withoutSaved(saved, term.startDate)
    }

    fun attach(data: JsonObject): JsonObject {
        val request = query ?: return data
        return buildJsonObject {
            data.forEach { (k, v) -> put(k, v) }
            put("calendarWindow", request)
            put("calendarToken", token)
        }
    }
}

internal fun scheduleForm(name: String, owner: String?, at: Long, calendar: FormCalendar): JsonObject {
    val now = campusDateTimeOf(at)
    val today = now.date
    val (code, base) = launcherTerm(owner, at)
    val term = if (name == "TwoDayCard") base?.copy(calendar = calendar.events(
        owner, code, base, today, ScheduleCards.LOOKAHEAD_DAYS.toInt() + 3,
    )) else base
    return buildJsonObject {
        put("nextChangeMs", ScheduleCards.nextRefreshAt(now, term?.coursesOn(today).orEmpty()) - at)
        if (name == "TwoDayCard") {
            val data = ScheduleCards.twoDayData(today, term)
            put("week", data.weekText)
            put("day", data.monthText + data.dayNumber + "日 " + data.dowText)
            column("first", data.today, data.todayEmpty)
            column("second", data.tomorrow, data.tomorrowEmpty)
        } else {
            val prefs = browseStore(owner)
            val (day, offset) = prefs.withFreshSnapshot {
                val savedDate = prefs.getString("date")?.let {
                    runCatching { parseIsoDateToEpochDay(it) }.getOrNull()
                }
                val delta = when (name) {
                    "ScheduleCard:prev" -> -1
                    "ScheduleCard:next" -> 1
                    else -> 0
                }
                ScheduleCards.browse(today, savedDate, delta) { weekday ->
                    prefs.getInt("day", weekday) to prefs.getInt("offset", 0)
                }.also {
                    if (delta != 0) {
                        prefs.putString("date", today.toString())
                        prefs.putInt("day", it.first)
                        prefs.putInt("offset", it.second)
                    }
                }
            }
            val data = ScheduleCards.selectedDay(term, now, offset, day) { from, days ->
                calendar.events(owner, code, term, from, days)
            }
            put("week", data.weekText)
            put("day", data.dayText)
            column("first", data.courses, data.empty, compact = true)
        }
    }
}
