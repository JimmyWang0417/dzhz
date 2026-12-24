package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.window.WindowDialog

internal class ScheduleCalendarSync(
    private val host: ScheduleHost,
    private val vm: ScheduleViewModel,
    private val scope: CoroutineScope,
) {
    data class Review(
        val key: CalendarSyncKey,
        val destination: CalendarSyncDestination?,
        val changes: List<CalendarSyncChange>,
        val unchanged: List<CalendarSyncFields>,
        val course: CustomCourse?,
        val week: Int,
        val isCurrent: () -> Boolean,
    )

    var review by mutableStateOf<Review?>(null)
        private set
    var busy by mutableStateOf(false)
        private set

    fun choices(): List<CalendarSyncOccurrence> {
        if (host.systemCalendarWriter == null || busy) return emptyList()
        val start = vm.startOfTerm ?: return emptyList()
        return vm.customCourses.mapNotNull {
            calendarSyncOccurrence(it, host.login.accountId, vm.selectedTermCode, start, vm.currentWeek)
        }.sortedBy { it.fields.startMs }
    }

    fun hasTimetable() = host.systemCalendarWriter != null && !busy && !vm.isLoading && !vm.isSwitching &&
        vm.startOfTerm != null && vm.accountId.isNotEmpty() && vm.accountId == host.login.accountId &&
        vm.courses.any { it.isTeachingIn(vm.currentWeek) }

    fun prepareTimetable() {
        if (hasTimetable()) prepare(null)
    }

    fun prepare(occurrence: CalendarSyncOccurrence?) {
        val writer = host.systemCalendarWriter ?: return
        val captured = vm.captureScheduleSession()
        val start = vm.startOfTerm ?: return
        val account = vm.accountId
        val term = vm.selectedTermCode
        val week = vm.currentWeek
        // 只取已按节假日过滤的本人教务课表，不使用含好友、考试和系统日历的展示层合并结果。
        val courses = vm.courses
        val course = occurrence?.course
        val current = {
            captured() && host.login.accountId == account && vm.accountId == account &&
                vm.selectedTermCode == term && vm.startOfTerm == start && vm.currentWeek == week &&
                (course != null || vm.courses === courses)
        }
        if (course != null && calendarSyncOccurrence(course, account, term, start, week) != occurrence) return
        if (review?.isCurrent?.invoke() == true) return
        review = null
        run(current) {
            if (!writer.authorize(readOnly = true)) {
                showBriefMessage("日历读取权限未授予，可改用 ICS 文件")
                return@run
            }
            requireSaved(course, current)
            val entries = withContext(host.io) {
                if (occurrence == null) CalendarSyncIds.timetable(courses, account, term, start, week, current)
                else mapOf(CalendarSyncIds.keyFor(occurrence, current) to occurrence.fields)
            }
            if (entries.isEmpty()) return@run
            val previews = entries.mapValues { writer.preview(it.key) }
            val target = previews.values.first().destination
            check(previews.values.all { it.destination == target }) { "系统日历已变化，请重新预览" }
            val changes = mutableListOf<CalendarSyncChange>()
            val unchanged = mutableListOf<CalendarSyncFields>()
            entries.forEach { (key, fields) ->
                val change = reviewedChange(key, fields, previews.getValue(key))
                if (change == null) unchanged += fields else changes += change
            }
            if (!current()) return@run
            if (changes.isEmpty() && !canRename) showBriefMessage("已与系统日历一致")
            else review = Review(entries.keys.first(), target, changes, unchanged, course, week, current)
        }
    }

    fun dismiss() {
        if (!busy) review = null
    }

    val canRename get() = host.systemCalendarWriter?.renameCalendar != null

    fun rename(expected: Review, alias: String) {
        val writer = host.systemCalendarWriter ?: return
        val rename = writer.renameCalendar ?: return
        val destination = expected.destination ?: return
        if (review !== expected || destination.calendarId == null || alias.isBlank()) return
        run(expected.isCurrent) {
            try {
                check(writer.authorize(readOnly = false)) { "日历写入权限未授予" }
                requireSaved(expected.course, expected.isCurrent)
                rename(expected.key, destination, alias, expected.isCurrent)
                if (expected.isCurrent()) showBriefMessage("已修改日历名称，日程未变")
            } finally {
                review = null
            }
        }
    }

    fun confirm(expected: Review, alias: String = "") {
        if (expected.changes.isEmpty()) return
        if (review !== expected || !expected.isCurrent()) {
            dismiss()
            return
        }
        val writer = host.systemCalendarWriter ?: return
        run(expected.isCurrent) {
            try {
                if (!writer.authorize(readOnly = false)) {
                    showBriefMessage("日历写入权限未授予，可改用 ICS 文件")
                    return@run
                }
                requireSaved(expected.course, expected.isCurrent)
                val confirmed = expected.changes.map { change ->
                    if (reviewedChange(change.key, change.fields, writer.preview(change.key)) != change) {
                        showBriefMessage("系统日历已变化，请重新预览")
                        return@run
                    }
                    val destination = change.destination
                    if (destination != null && destination.calendarId == null && alias.isNotBlank()) {
                        change.copy(destination = destination.copy(displayName = calendarSyncDisplayName(change.key, alias)))
                    } else change
                }
                writer.write(confirmed, expected.isCurrent)
                if (!expected.isCurrent()) return@run
                host.onSystemCalendarChanged()
                showBriefMessage("已同步 ${confirmed.size} 条日程")
            } finally {
                review = null
            }
        }
    }

    private fun reviewedChange(key: CalendarSyncKey, fields: CalendarSyncFields, preview: CalendarSyncReview) =
        calendarSyncChange(key, fields, preview.matches)?.copy(destination = preview.destination)

    private suspend fun requireSaved(course: CustomCourse?, current: () -> Boolean) {
        if (!current()) throw CancellationException("账号或学期已切换")
        if (course == null) return
        val matches = withContext(host.io) { host.customCourses.getByTerm(course.accountId, course.termCode) }
        if (!current()) throw CancellationException("账号或学期已切换")
        check(matches.singleOrNull { it.id == course.id } == course) { "自建日程已变化，请重新预览" }
    }

    private fun run(isCurrent: () -> Boolean, action: suspend () -> Unit) {
        if (busy || !isCurrent()) return
        busy = true
        scope.launch {
            try {
                action()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                if (isCurrent()) showBriefMessage(com.xjtu.toolbox.error.FriendlyError.of(error, "同步系统日历"))
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun ScheduleCalendarSyncDialog(sync: ScheduleCalendarSync) {
    val review = sync.review?.takeIf { it.isCurrent() } ?: return
    val changes = review.changes
    val updating = changes.count { it.previous != null }
    val target = review.destination
    var alias by remember(review) { mutableStateOf("") }
    val proposed = calendarSyncDisplayName(review.key, alias)
    val renaming = target?.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    WindowDialog(
        show = true,
        title = if (review.course == null) "同步第${review.week}周的教务课表" else "同步自建日程",
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                if (target != null && (target.calendarId == null || sync.canRename)) {
                    TextField(value = alias, onValueChange = { alias = it.take(32) }, singleLine = true,
                        label = "日历备注（可选，在系统日历中可见）", enabled = !sync.busy)
                }
                val destination = if (target?.calendarId == null && alias.isNotBlank()) proposed
                    else target?.displayName ?: "岱宗盒子课表"
                if (renaming) {
                    Text("仅将「$destination」改名为「$proposed」，不更改日程。")
                } else {
                    Text("目标日历：$destination")
                    Text("新增 ${changes.size - updating} 条，更新 $updating 条，未变 ${review.unchanged.size} 条")
                    if (review.course == null) Text("调课后新时段会新增日程，旧日程需自行移除。")
                    changes.forEach { change ->
                        change.previous?.let { Text("原日程\n${calendarSyncSummary(it.fields)}") }
                        val action = if (change.previous == null) "新增" else "更新为"
                        Text("$action\n${calendarSyncSummary(change.fields)}", modifier = Modifier.padding(top = 8.dp))
                    }
                    review.unchanged.forEach { Text("未变 · ${it.title} · ${calendarSyncDateTime(it.startMs)}") }
                }
            }
            if (renaming) TextButton(
                text = "确认改名", enabled = !sync.busy, onClick = { sync.rename(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            ) else if (changes.isNotEmpty()) TextButton(
                text = if (sync.busy) "处理中…" else "确认同步",
                enabled = !sync.busy,
                onClick = { sync.confirm(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            TextButton(
                text = "取消", enabled = !sync.busy, onClick = { sync.dismiss() },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun calendarSyncSummary(fields: CalendarSyncFields): String = listOf(
    fields.title,
    "${calendarSyncDateTime(fields.startMs)} 至 ${calendarSyncDateTime(fields.endMs)}",
    fields.location,
    fields.description,
).filter(String::isNotBlank).joinToString("\n")

internal fun calendarSyncDateTime(ms: Long): String = campusDateTimeOf(ms).let {
    "${it.date} ${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}"
}

private const val CALENDAR_LAUNCH_WINDOW_MS = 10_000L

/** 普通日程详情不涉及同步预览。即使是过去的日程，也可以去系统日历手动查找。 */
internal suspend fun SystemCalendarOpener.openFromDetails(
    event: SystemCalendarEvent,
    requestedAt: Long,
    current: () -> Boolean,
    now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
): String? {
    currentCoroutineContext().ensureActive()
    if (!current()) return null
    val opened = try {
        when (this) {
            is SystemCalendarOpener.Exact -> open(event)
            is SystemCalendarOpener.Home -> {
                val deadline = requestedAt + CALENDAR_LAUNCH_WINDOW_MS
                if (now() !in requestedAt until deadline) return null
                visit(requestedAt, deadline)
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        false
    }
    currentCoroutineContext().ensureActive()
    if (opened || !current()) return null
    return when (this) {
        is SystemCalendarOpener.Exact -> "没有能打开这条日程的日历应用"
        is SystemCalendarOpener.Home -> "未能确认系统日历已打开，请手动查找这条日程"
    }
}
