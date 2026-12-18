package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarRow
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.settings.CalendarReadPermission
import com.xjtu.toolbox.settings.IcsPicker
import com.xjtu.toolbox.settings.CalendarReadHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

/** Only the document chosen by the user goes to the shared import preview. */
internal fun phoneIcsPicker(onLoaded: (String) -> Unit) = IcsPicker {
    val text = try {
        Host.call("calendarPick", "")
    } catch (error: HostError) {
        if (!error.message.orEmpty().startsWith("已取消")) Host.notify(error.message ?: "无法读取日历文件")
        return@IcsPicker
    }
    onLoaded(text)
}

/** CalendarKit reads only. This state notifies the shared schedule when its selections change. */
internal object PhoneCalendar : CalendarReadHost {
    val changes = MutableStateFlow(0L)
    override val preferences = SystemCalendarPreferences(onChanged = { changes.value++ })

    override suspend fun hasReadPermission(): Boolean = call("calendarReadStatus") in setOf("own", "whole")

    override suspend fun requestRead(): CalendarReadPermission =
        if (call("calendarReadRequest", "own") in setOf("own", "whole")) CalendarReadPermission.GRANTED
        else CalendarReadPermission.DENIED

    override suspend fun requestAdditionalCalendars(): Boolean = call("calendarReadRequest", "whole") == "whole"

    override suspend fun sources(): List<SystemCalendarSource> =
        decode<List<CalendarSource>>(call("calendarReadSources")).orEmpty().map {
            SystemCalendarSource(it.id, it.name, it.account)
        }

    suspend fun events(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!preferences.enabled) return emptyList()
        val revision = changes.value
        val window = CalendarWindow(from.toEpochMilliseconds(), to.toEpochMilliseconds(), preferences.selectedCalendars)
        val rows = decode<List<CalendarRow>>(call("calendarReadWindow", Json.encodeToString(window))).orEmpty()
        currentCoroutineContext().ensureActive()
        if (!preferences.enabled || changes.value != revision) return emptyList()
        return SystemCalendarRules.toEvents(rows.map(CalendarRow::toScheduleRow), TimeZone.currentSystemDefault())
    }

    private suspend fun call(op: String, value: String = ""): String? = try {
        Host.call(op, value)
    } catch (_: HostError) {
        null
    }

    private inline fun <reified T> decode(raw: String?): T? =
        raw?.takeIf(String::isNotBlank)?.let { runCatching { Json.decodeFromString<T>(it) }.getOrNull() }

    @Serializable private data class CalendarSource(val id: String, val name: String, val account: String)
    @Serializable private data class CalendarWindow(val from: Long, val to: Long, val selected: Set<String>)
    @Serializable private data class CalendarRow(
        val title: String? = null,
        val beginMillis: Long,
        val endMillis: Long,
        val allDay: Boolean,
        val location: String? = null,
        val calendarName: String,
        val uid: String? = null,
        val eventId: Long,
    ) {
        fun toScheduleRow() = SystemCalendarRow(
            title, beginMillis, endMillis, allDay, location, calendarName, uid, eventId = eventId,
        )
    }
}
