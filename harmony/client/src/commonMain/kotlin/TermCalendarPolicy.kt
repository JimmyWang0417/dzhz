package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.schedule.CalendarSyncBatchPlan
import com.xjtu.toolbox.schedule.CalendarSyncChange
import com.xjtu.toolbox.schedule.CalendarSyncKey

/**
 * HarmonyOS system calendar write guardrails for #1199.
 *
 * The current CalendarKit host (`Calendar.ets`) only supports single `self-created`
 * event preview/add/update and forbids silent deletions or batch timetable mutations.
 */
internal object HarmonyTermCalendarPolicy {
    const val UNSUPPORTED_TIMETABLE_WRITE_MESSAGE =
        "鸿蒙端暂不支持整学期课表直写，请改用 ICS 导出"
    const val UNSUPPORTED_DELETE_MESSAGE =
        "鸿蒙端暂不支持删除系统日历日程，请在系统日历中手动移除"

    /** Returns a user-facing error when any change targets an unsupported source. */
    fun rejectUnsupportedChanges(changes: List<CalendarSyncChange>): String? =
        if (changes.any { it.key.source != CalendarSyncKey.SOURCE }) {
            UNSUPPORTED_TIMETABLE_WRITE_MESSAGE
        } else {
            null
        }

    /** Rejects any deletion or unsupported timetable write before touching CalendarKit. */
    fun rejectUnsupportedPlan(plan: CalendarSyncBatchPlan): String? =
        if (plan.removals.isNotEmpty()) {
            UNSUPPORTED_DELETE_MESSAGE
        } else {
            rejectUnsupportedChanges(plan.changes)
        }

    /** Returns the positive calendar ID when the destination is already confirmed. */
    fun confirmedCalendarId(change: CalendarSyncChange): Long? =
        change.destination?.calendarId?.takeIf { it > 0L }
}
