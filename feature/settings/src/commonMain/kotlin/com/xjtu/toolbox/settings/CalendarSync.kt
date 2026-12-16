package com.xjtu.toolbox.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.overlay.MorphSheet
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** 本应用写入系统日历的一次课，起止时间为 epoch 毫秒。 */
@Serializable
data class SyncedLesson(
    val term: String,
    val title: String,
    val location: String,
    val start: Long,
    val end: Long,
)

/** 宿主负责文件、权限、日历操作及结果提示。失败时返回 null 或 false，让面板保持原状。 */
interface CalendarSyncHost {
    suspend fun listLessons(): List<SyncedLesson>?
    suspend fun clearTerm(term: String): Boolean
    suspend fun syncTerm(term: String, content: String): Boolean
    suspend fun saveFile(name: String, content: String): Boolean
}

/** 只接收日程页生成的课表，导入的外部 ICS 走预览流程，不能整学期覆盖。 */
class CalendarExportState {
    private data class Timetable(val name: String, val content: String) {
        val term = name.removeSuffix("_日程.ics")
        val count = content.lineSequence().count { it == "BEGIN:VEVENT" }
    }

    private var pending by mutableStateOf<Timetable?>(null)

    fun offer(name: String, content: String) {
        pending = Timetable(name, content)
    }

    @Composable
    fun Sheet(host: CalendarSyncHost) {
        val data = pending ?: return
        val scope = rememberCoroutineScope()
        var visible by remember(data) { mutableStateOf(true) }
        var busy by remember(data) { mutableStateOf(false) }
        var confirm by remember(data) { mutableStateOf(false) }
        fun send(sync: Boolean) {
            if (busy || !visible) return
            busy = true
            scope.launch {
                try {
                    val success = if (sync) host.syncTerm(data.term, data.content)
                        else host.saveFile(data.name, data.content)
                    if (success) visible = false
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
}
