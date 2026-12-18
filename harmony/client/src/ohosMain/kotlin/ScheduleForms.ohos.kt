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
import kotlinx.datetime.isoDayNumber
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
internal fun launcherTerm(owner: String?, at: Long): Pair<String?, ScheduleCards.TermSchedule?> {
    val now = campusDateTimeOf(at)
    val files = PrivateScheduleStorage(owner) { true }
    files.reloadExternal()
    val cache = KeyValueScheduleCacheStore(FileStore(), timetable = files)
    val agenda = runBlocking { TermAgenda.load(cache, files.customCourses, owner, rememberCourseNames = false) }
    val term = agenda?.takeIf { it.synced }?.let {
        val colors = CourseColors.forWidget(owner, termCourseColorNames(it.courses))
        ScheduleCards.TermSchedule(now, { key -> colors.colorOf(key).toArgb() }, it.courses, it.start,
            HolidayCalendar { null }.peekCached(cache), ScheduleCache.readExams(cache, it.termCode).orEmpty(),
            showExamPlace = ScheduleCards.showExamPlace(), totalWeeks = it.totalWeeks)
    }
    return agenda?.termCode to term
}

internal fun scheduleForm(name: String, owner: String?, at: Long): JsonObject {
    val now = campusDateTimeOf(at)
    val today = now.date
    val term = launcherTerm(owner, at).second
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
                val fresh = prefs.getString("date") == today.toString()
                val day = if (fresh) prefs.getInt("day", today.dayOfWeek.isoDayNumber).coerceIn(1, 7)
                    else today.dayOfWeek.isoDayNumber
                val offset = if (fresh) prefs.getInt("offset", 0)
                    .coerceIn(ScheduleCards.MIN_WEEK_OFFSET, ScheduleCards.MAX_WEEK_OFFSET) else 0
                val delta = when (name) {
                    "ScheduleCard:prev" -> -1
                    "ScheduleCard:next" -> 1
                    else -> 0
                }
                ScheduleCards.shift(day, offset, delta).also {
                    if (delta != 0) {
                        prefs.putString("date", today.toString())
                        prefs.putInt("day", it.first)
                        prefs.putInt("offset", it.second)
                    }
                }
            }
            val data = ScheduleCards.selectedDay(term, now, offset, day)
            put("week", data.weekText)
            put("day", data.dayText)
            column("first", data.courses, data.empty, compact = true)
        }
    }
}
