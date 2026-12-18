package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.window.WindowDialog

internal class ScheduleCalendarSync(
    private val host: ScheduleHost,
    private val vm: ScheduleViewModel,
    private val scope: CoroutineScope,
) {
    data class Review(
        val change: CalendarSyncChange,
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
            val change = calendarSyncChange(key, occurrence.fields, writer.read(key))
            if (!current()) return@run
            if (change == null) showBriefMessage("这次日程已与系统日历一致")
            else review = Review(change, course, current)
        }
    }

    fun dismiss() {
        if (!busy) review = null
    }

    fun confirm(expected: Review) {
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
                val change = expected.change
                if (calendarSyncChange(change.key, change.fields, writer.read(change.key)) != change) {
                    showBriefMessage("系统日历已变化，请重新预览")
                    return@run
                }
                val id = writer.write(change, expected.isCurrent)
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
    val updating = change.previous != null
    BackHandler { sync.dismiss() }
    WindowDialog(
        show = true,
        title = if (updating) "更新系统日历" else "新增到系统日历",
        onDismissRequest = { sync.dismiss() },
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.heightIn(max = 250.dp).verticalScroll(rememberScrollState())) {
                change.previous?.let {
                    Text("原日程\n${calendarSyncSummary(it.fields)}")
                }
                Text("将写入「岱宗盒子课表」\n${calendarSyncSummary(change.fields)}")
            }
            TextButton(
                text = if (sync.busy) "处理中…" else if (updating) "确认更新" else "确认新增",
                enabled = !sync.busy,
                onClick = { sync.confirm(review) },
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
