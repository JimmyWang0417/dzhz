package com.xjtu.toolbox.harmony

import androidx.compose.runtime.*
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.overlay.MorphSheet
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

private data class Timetable(val name: String, val content: String) {
    val term = name.removeSuffix("_日程.ics")
    val count = content.lineSequence().count { it == "BEGIN:VEVENT" }
}

@Serializable
private data class SavedLesson(
    val term: String, val title: String, val location: String, val start: Long, val end: Long,
)

/** Scope this object to PhoneScheduleHost. No calendar access on startup or refresh. */
internal class PhoneCalendar {
    private var pending by mutableStateOf<Timetable?>(null)

    // ScheduleScreen has already applied course changes, holidays and custom
    // clock times via ScheduleExport. Both destinations consume the same export.
    fun export(content: String, fileName: String, mimeType: String): Boolean {
        if (mimeType != "text/calendar") return false
        pending = Timetable(fileName, content)
        return true
    }

    @Composable
    fun ExportSheet() {
        val data = pending ?: return
        val scope = rememberCoroutineScope()
        var visible by remember(data) { mutableStateOf(true) }
        var busy by remember(data) { mutableStateOf(false) }
        var confirm by remember(data) { mutableStateOf(false) }
        fun send(sync: Boolean) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    val message = if (sync) {
                        Host.call("calendarSync", data.term, data.content)
                    } else {
                        Host.call("save", data.content, data.name)
                        "课表已保存"
                    }
                    Host.notify(message)
                    visible = false
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HostError) {
                    Host.notify(e.message ?: "导出失败")
                } finally {
                    busy = false
                }
            }
        }
        MorphSheet(
            visible = visible, anchor = null, allowDismiss = !busy,
            onDismissRequest = { visible = false },
            onDismissed = { pending = null },
            title = if (busy) "正在处理课表…" else "${data.term} 学期 · ${data.count} 条日程",
        ) {
            CouiSettingsCard {
                if (confirm) {
                    CouiPreferenceItem(
                        title = "更新本机同学期课表？",
                        summary = "同一学期只保留这一份。此前由岱宗盒子写入该学期的课表会随之更新，含其他登录账号的课程。其他日程不受影响。",
                    )
                    ArrowPreference("确认同步", { send(true) }, enabled = !busy)
                    ArrowPreference("返回", { confirm = false }, enabled = !busy)
                } else {
                    ArrowPreference(
                        title = "保存 ICS 文件", summary = "选择保存位置，无需日历权限",
                        onClick = { send(false) }, enabled = !busy,
                    )
                    if (data.count > 0) {
                        ArrowPreference(
                            title = "同步到系统日历", summary = "仅在点击同步时更新，调课后请再次同步",
                            onClick = { confirm = true }, enabled = !busy,
                        )
                    } else {
                        CouiPreferenceItem("没有可同步的课程", summary = "清理已同步课表请前往「系统日历与导入」")
                    }
                }
            }
        }
    }

    @Composable
    fun Panel(onIcs: (String) -> Unit, onDismiss: () -> Unit) {
        val scope = rememberCoroutineScope()
        var visible by remember { mutableStateOf(true) }
        var busy by remember { mutableStateOf(false) }
        var selected by remember { mutableStateOf<String?>(null) }
        var page by remember { mutableIntStateOf(0) }
        var confirmClear by remember { mutableStateOf(false) }
        var loaded by remember { mutableStateOf<List<SavedLesson>?>(null) }
        var picked by remember { mutableStateOf<String?>(null) }
        fun perform(block: suspend () -> Unit) {
            if (busy) return
            busy = true
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: HostError) {
                    if (!e.message.orEmpty().startsWith("已取消")) Host.notify(e.message ?: "日历操作失败")
                } catch (_: Exception) {
                    Host.notify("无法读取日历数据，请稍后重试")
                } finally {
                    busy = false
                }
            }
        }

        val term = selected
        val lessons = loaded.orEmpty().filter { it.term == term }
        MorphSheet(
            visible = visible, anchor = null, allowDismiss = !busy,
            onDismissRequest = { visible = false },
            onDismissed = { onDismiss(); picked?.let(onIcs) },
            title = when {
                busy -> "正在处理日历…"
                term != null -> "$term · ${lessons.size} 条"
                else -> "系统日历与导入"
            },
        ) {
            if (term == null) {
                CouiSettingsCard {
                    CouiPreferenceItem("同步当前课表", summary = "选择日程页「导出日历 (ICS)」后，点「同步到系统日历」。")
                    ArrowPreference(
                        "查看或清理已同步课表", summary = "仅查看岱宗盒子写入本机系统日历的课程",
                        enabled = !busy, onClick = {
                            perform {
                                val json = Host.call("calendarList", "")
                                loaded = AppJson.decodeFromString<List<SavedLesson>>(json).sortedBy { it.start }
                            }
                        },
                    )
                    ArrowPreference(
                        "从 ICS 文件导入", summary = "预览外部日程，选择后加入本次登录的课表",
                        enabled = !busy, onClick = {
                            perform { picked = Host.call("calendarPick", ""); visible = false }
                        },
                    )
                }
                loaded?.let { all ->
                    CouiSettingsCard {
                        if (all.isEmpty()) CouiPreferenceItem("尚未同步课表")
                        for ((code, rows) in all.groupBy { it.term }.entries.sortedByDescending { it.key }) {
                            ArrowPreference(code, { selected = code; page = 0 }, summary = "${rows.size} 条日程")
                        }
                    }
                }
            } else if (confirmClear) {
                CouiSettingsCard {
                    CouiPreferenceItem("从系统日历移除这 ${lessons.size} 条课表日程？", summary = "仅清理岱宗盒子写入的 $term 学期日程，保留应用内课表。")
                    ArrowPreference("确认移除", enabled = !busy, onClick = {
                        perform {
                            Host.notify(Host.call("calendarClear", term))
                            loaded = loaded.orEmpty().filterNot { it.term == term }
                            confirmClear = false
                            selected = null
                        }
                    })
                    ArrowPreference("取消", { confirmClear = false }, enabled = !busy)
                }
            } else {
                CouiSettingsCard {
                    ArrowPreference("返回学期列表", { selected = null })
                    for (lesson in lessons.drop(page * 8).take(8)) {
                        val date = campusDateTimeOf(lesson.start).date
                        val clock = "${campusClockText(lesson.start)}–${campusClockText(lesson.end)}"
                        CouiPreferenceItem(lesson.title, summary = "$date  $clock  ${lesson.location}")
                    }
                    if (page > 0) ArrowPreference("上一页", { page-- })
                    if ((page + 1) * 8 < lessons.size) ArrowPreference("下一页", { page++ })
                    ArrowPreference("清理本学期已同步课表", { confirmClear = true })
                }
            }
        }
    }
}
