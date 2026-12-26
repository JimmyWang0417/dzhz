package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.schedule.CalendarSyncBatchPlan
import com.xjtu.toolbox.schedule.CalendarSyncChange
import com.xjtu.toolbox.schedule.CalendarSyncCommitted
import com.xjtu.toolbox.schedule.CalendarSyncIds
import com.xjtu.toolbox.schedule.CalendarSyncKey
import com.xjtu.toolbox.schedule.CalendarSyncReview
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarPreferences
import com.xjtu.toolbox.schedule.SystemCalendarRow
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.SystemCalendarSource
import com.xjtu.toolbox.schedule.SystemCalendarWriter
import com.xjtu.toolbox.schedule.calendarSyncDisplayName
import com.xjtu.toolbox.settings.CalendarReadPermission
import com.xjtu.toolbox.settings.IcsPicker
import com.xjtu.toolbox.settings.CalendarReadHost
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CancellationException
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
    override val preferences = SystemCalendarPreferences(onChanged = { changes.value++; Host.post("updateForms", "schedule") })

    override val supportsAgentCalendar = true
    suspend fun readScope(): String? = call("calendarReadStatus")?.takeIf { it == "own" || it == "whole" }
    override suspend fun hasReadPermission(): Boolean = readScope() != null

    override suspend fun requestRead(): CalendarReadPermission =
        if (call("calendarReadRequest", "own") in setOf("own", "whole")) CalendarReadPermission.GRANTED
        else CalendarReadPermission.DENIED

    override suspend fun requestAdditionalCalendars(): Boolean = call("calendarReadRequest", "whole") == "whole"

    override fun openAppSettings() { Host.post("calendarReadSettings", "") }

    override suspend fun sources(): List<SystemCalendarSource> =
        decode<List<CalendarSource>>(call("calendarReadSources")).orEmpty().map {
            SystemCalendarSource(it.id, it.name, it.account)
        }

    suspend fun events(from: Instant, to: Instant, accountNamespace: String?): List<SystemCalendarEvent> {
        if (!preferences.enabled) return emptyList()
        val revision = changes.value
        val window = CalendarWindow(
            from.toEpochMilliseconds(), to.toEpochMilliseconds(), preferences.selectedCalendars, accountNamespace,
        )
        val rows = call("calendarReadWindow", Json.encodeToString(window))
        currentCoroutineContext().ensureActive()
        if (!preferences.enabled || changes.value != revision) return emptyList()
        return decodeEvents(rows)
    }

    internal fun decodeEvents(raw: String?): List<SystemCalendarEvent> {
        val rows = decode<List<CalendarRow>>(raw).orEmpty()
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
    @Serializable internal data class CalendarWindow(
        val from: Long, val to: Long, val selected: Set<String>, val accountNamespace: String?,
    )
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

internal class PhoneCalendarWriter(private val isCurrent: () -> Boolean) : SystemCalendarWriter {
    val visitCalendar: suspend (Long, Long) -> Boolean = { requestedAt, launchBefore ->
        call("calendarOpen", "$requestedAt,$launchBefore") == "1"
    }

    val openEvent: suspend (SystemCalendarEvent) -> Boolean = { event ->
        val opened = if (event.eventId > 0L) {
            val reply = call("calendarReadOpenEvent", event.eventId.toString())
            reply == "opened" || reply == "1"
        } else {
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            visitCalendar(now, now + 1500L)
        }
        if (opened && isCurrent()) {
            PhoneCalendar.changes.value++
            Host.post("updateForms", "schedule")
        }
        opened
    }

    override suspend fun authorize(readOnly: Boolean): Boolean =
        call("calendarSyncPermission", if (readOnly) "read" else "write") == "1"

    override val supportsTermSync: Boolean = false

    // Calendar.ets has no non-interactive auth check or timetable batch write op.
    override fun hasAuthorization(readOnly: Boolean): Boolean = false

    override suspend fun read(key: CalendarSyncKey): List<CalendarSyncSnapshot> =
        preview(key).matches

    override suspend fun preview(key: CalendarSyncKey): CalendarSyncReview {
        val snapshot = mobileAccounts.withIdentityLock {
            mobileAccounts.state.value.takeIf { isCurrent() }
        } ?: throw CancellationException("账号已切换")
        val account = snapshot.active ?: throw CancellationException("账号已切换")
        if (CalendarSyncIds.knownNamespace(account.accountId) != key.accountNamespace) {
            throw CancellationException("日历账号归属已变化")
        }
        val name = if (snapshot.accounts.size == 1) "岱宗盒子课表" else calendarSyncDisplayName(key, null)
        val request = CalendarPreviewRequest(key, name)
        return Json.decodeFromString(call("calendarSyncPreview", Json.encodeToString(request)))
    }

    override suspend fun write(
        changes: List<CalendarSyncChange>,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted,
    ) {
        HarmonyTermCalendarPolicy.rejectUnsupportedChanges(changes)?.let { throw HostError(it) }
        for (change in changes) {
            call("calendarSyncWrite", Json.encodeToString(change), isCurrent).toLongOrNull()
                ?: throw HostError("系统日历结果无法确认")
            HarmonyTermCalendarPolicy.confirmedCalendarId(change)?.let { calendarId ->
                onCommitted(calendarId, listOf(change), emptyList())
            }
        }
    }

    override suspend fun applyTermPlan(
        plan: CalendarSyncBatchPlan,
        isCurrent: () -> Boolean,
        onCommitted: CalendarSyncCommitted,
    ) {
        HarmonyTermCalendarPolicy.rejectUnsupportedPlan(plan)?.let { throw HostError(it) }
        if (plan.changes.isNotEmpty()) {
            write(plan.changes, isCurrent, onCommitted)
        }
    }

    private suspend fun call(op: String, payload: String, validReview: () -> Boolean = { true }): String {
        val valid = { isCurrent() && validReview() }
        if (!valid()) throw CancellationException("账号或学期已切换")
        val value = Host.call(op, payload, enqueueWith = { enqueue ->
            mobileAccounts.withIdentityLock { if (valid()) enqueue() }
        })
        if (!valid()) throw CancellationException("账号或学期已切换")
        return value
    }

    @Serializable private data class CalendarPreviewRequest(val key: CalendarSyncKey, val newDisplayName: String)
}
