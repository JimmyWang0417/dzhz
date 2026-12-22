package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.basic.TextField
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
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.time.Clock

internal class ScheduleCalendarSync(
    private val host: ScheduleHost,
    private val vm: ScheduleViewModel,
    private val scope: CoroutineScope,
) {
    data class Review(
        val key: CalendarSyncKey,
        val before: CalendarSyncReview,
        val change: CalendarSyncChange?,
        val canVisit: Boolean,
        val course: CustomCourse,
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

    fun prepare(occurrence: CalendarSyncOccurrence) {
        val writer = host.systemCalendarWriter ?: return
        val captured = host.captureSession()
        val start = vm.startOfTerm ?: return
        val course = occurrence.course
        val current = {
            captured() && host.login.accountId == course.accountId &&
                vm.selectedTermCode == course.termCode && vm.startOfTerm == start
        }
        val latest = calendarSyncOccurrence(course, host.login.accountId, vm.selectedTermCode, start, occurrence.week)
        if (latest != occurrence || review?.isCurrent?.invoke() == true) return
        review = null
        run(current) {
            if (!writer.authorize(readOnly = true)) {
                showBriefMessage("日历读取权限未授予，可改用 ICS 文件")
                return@run
            }
            requireSaved(course, current)
            val key = withContext(host.io) { CalendarSyncIds.keyFor(occurrence, current) }
            val before = writer.preview(key)
            val change = reviewedChange(key, occurrence.fields, before)
            if (!current()) return@run
            val canVisit = writer.visitCalendar != null && before.canVisit(Clock.System.now().toEpochMilliseconds())
            if (change == null && !canVisit && !canRename) showBriefMessage("这次日程已与系统日历一致")
            else review = Review(key, before, change, canVisit, course, current)
        }
    }

    fun dismiss() {
        if (!busy) review = null
    }

    fun visit(expected: Review) {
        if (review !== expected || !expected.canVisit || !expected.isCurrent()) return
        val writer = host.systemCalendarWriter ?: return
        val open = writer.visitCalendar ?: return
        val requestedAt = Clock.System.now().toEpochMilliseconds()
        val launchBefore = minOf(requestedAt + CALENDAR_LAUNCH_WINDOW_MS, expected.before.matches.single().fields.startMs)
        run(expected.isCurrent) {
            try {
                requireSaved(expected.course, expected.isCurrent)
                val fresh = writer.preview(expected.key)
                if (!expected.isCurrent()) return@run
                if (fresh != expected.before || !fresh.canVisit(Clock.System.now().toEpochMilliseconds())) {
                    showBriefMessage("系统日历已变化或日程已开始，请重新预览")
                    return@run
                }
                if (!open(requestedAt, launchBefore)) {
                    if (expected.isCurrent()) showBriefMessage("未能确认日历操作，请手动打开系统日历核对")
                    return@run
                }
                requireSaved(expected.course, expected.isCurrent)
                val after = writer.preview(expected.key)
                if (!expected.isCurrent()) return@run
                val result = calendarVisitResult(expected.before, after)
                if (result == CalendarVisitResult.CHANGED || result == CalendarVisitResult.NOT_FOUND) {
                    host.onSystemCalendarChanged()
                }
                showBriefMessage(when (result) {
                    CalendarVisitResult.UNCHANGED -> "系统日程内容未变"
                    CalendarVisitResult.CHANGED -> "系统日程已修改，已保留你的修改"
                    CalendarVisitResult.NOT_FOUND -> "原日历中未找到这条日程，本地日程已保留"
                    CalendarVisitResult.UNKNOWN -> "无法确认日程状态，请重新核对"
                })
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (expected.isCurrent()) showBriefMessage("日程待核实，请检查系统日历和读取权限")
            } finally {
                review = null
            }
        }
    }

    val canRename get() = host.systemCalendarWriter?.renameCalendar != null

    fun rename(expected: Review, alias: String) {
        val writer = host.systemCalendarWriter ?: return
        val rename = writer.renameCalendar ?: return
        val destination = expected.before.destination ?: return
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
        val change = expected.change ?: return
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
                if (reviewedChange(change.key, change.fields, writer.preview(change.key)) != change) {
                    showBriefMessage("系统日历已变化，请重新预览")
                    return@run
                }
                val destination = change.destination
                val confirmed = if (destination != null && destination.calendarId == null && alias.isNotBlank()) {
                    change.copy(destination = destination.copy(displayName = calendarSyncDisplayName(change.key, alias)))
                } else change
                val id = writer.write(confirmed, expected.isCurrent)
                if (!expected.isCurrent()) return@run
                val previous = change.previous
                check(id > 0 && (previous == null || previous.eventId == id))
                host.onSystemCalendarChanged()
                showBriefMessage(if (previous == null) "已新增到系统日历" else "已更新系统日历")
            } finally {
                review = null
            }
        }
    }

    private fun reviewedChange(key: CalendarSyncKey, fields: CalendarSyncFields, preview: CalendarSyncReview) =
        calendarSyncChange(key, fields, preview.matches)?.copy(destination = preview.destination)

    private suspend fun requireSaved(course: CustomCourse, current: () -> Boolean) {
        if (!current()) throw CancellationException("账号或学期已切换")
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
    val change = review.change
    val updating = change?.previous != null
    val target = review.before.destination
    var alias by remember(review) { mutableStateOf("") }
    val proposed = calendarSyncDisplayName(review.key, alias)
    val renaming = target?.calendarId != null && sync.canRename && alias.isNotBlank()
    BackHandler { sync.dismiss() }
    WindowDialog(
        show = true,
        title = if (change == null) "已同步到系统日历" else if (updating) "更新系统日历" else "新增到系统日历",
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                change?.previous?.let {
                    Text("原日程\n${calendarSyncSummary(it.fields)}")
                }
                if (target != null && (target.calendarId == null || sync.canRename)) {
                    TextField(value = alias, onValueChange = { alias = it.take(32) }, singleLine = true,
                        label = "日历备注（可选，在系统日历中可见）", enabled = !sync.busy)
                }
                val destination = if (target?.calendarId == null && alias.isNotBlank()) proposed
                    else target?.displayName ?: "岱宗盒子课表"
                if (renaming) {
                    Text("仅将「$destination」改名为「$proposed」，不更改日程。")
                } else if (change == null) {
                    Text("「$destination」\n${calendarSyncSummary(review.before.matches.single().fields)}")
                } else {
                    Text("将写入「$destination」\n${calendarSyncSummary(change.fields)}")
                }
                if (review.canVisit) Text("如需修改或删除，请在系统日历中按原日期找到这条日程。返回后会重新核对，本地日程不变。")
            }
            if (renaming) TextButton(
                text = "确认改名", enabled = !sync.busy, onClick = { sync.rename(review, alias) },
                modifier = Modifier.fillMaxWidth(),
            ) else if (change != null) TextButton(
                text = if (sync.busy) "处理中…" else if (updating) "确认更新" else "确认新增",
                enabled = !sync.busy,
                onClick = { sync.confirm(review, alias) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
            if (review.canVisit) TextButton(
                text = "去系统日历处理", enabled = !sync.busy, onClick = { sync.visit(review) },
                modifier = Modifier.fillMaxWidth(),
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
