package com.xjtu.toolbox.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.CouiPreferenceItem
import com.xjtu.toolbox.ui.components.CouiSettingsCard
import com.xjtu.toolbox.ui.components.SmallTitle
import com.xjtu.toolbox.ui.overlay.MorphSheet
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.launch

/** 宿主注册系统文件选择器，只有用户点击「导入」才启动。取消或读取失败时不回传正文。 */
fun interface IcsPicker {
    suspend fun launch()
}

/**
 * 日程页的系统日历面板。读取各账户日程的开关由 [preferences] 提供，
 * 支持管理本应用写入的课表时传 [sync]。两者都不会在面板打开时触发写入。
 */
@Composable
fun SystemCalendarPanel(
    onIcs: (String) -> Unit,
    onDismiss: () -> Unit,
    rememberPicker: @Composable (onLoaded: (String) -> Unit) -> IcsPicker,
    sync: CalendarSyncHost? = null,
    preferences: @Composable () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    var visible by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var picked by remember { mutableStateOf<String?>(null) }
    var loaded by remember { mutableStateOf<List<SyncedLesson>?>(null) }
    var selected by remember { mutableStateOf<String?>(null) }
    val picker = rememberPicker { text ->
        picked = text
        visible = false
    }
    fun perform(block: suspend () -> Unit) {
        if (busy || !visible) return
        busy = true
        scope.launch {
            try {
                block()
            } finally {
                busy = false
            }
        }
    }

    val term = selected
    val lessons = remember(loaded, term) {
        if (term == null) emptyList() else loaded.orEmpty().filter { it.term == term }
    }
    // 等当前弹层收起后，再由日程页打开共用的 ICS 导入预览。
    MorphSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = {
            onDismiss()
            picked?.let(onIcs)
        },
        anchor = null,
        allowDismiss = !busy,
        title = when {
            busy -> "正在处理日历…"
            term != null -> "$term · ${lessons.size} 条"
            else -> "系统日历与导入"
        },
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (term == null || sync == null) {
                preferences()
                if (sync != null) {
                    SmallTitle("系统日历")
                    SyncedTerms(
                        loaded = loaded,
                        busy = busy,
                        onLoad = {
                            perform {
                                val saved = sync.listLessons()
                                if (saved != null) loaded = saved.sortedBy { it.start }
                            }
                        },
                        onSelect = { selected = it },
                    )
                }
                SmallTitle("导入")
                CouiSettingsCard {
                    ArrowPreference(
                        title = "导入日历文件 (ICS)",
                        summary = "存成本学期可编辑的自建日程；全天和跨天的跳过",
                        startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
                        enabled = !busy,
                        onClick = { perform { picker.launch() } },
                    )
                }
            } else {
                SyncedLessons(
                    term = term,
                    lessons = lessons,
                    busy = busy,
                    onBack = { selected = null },
                    onConfirmedClear = {
                        perform {
                            if (sync.clearTerm(term)) {
                                loaded = loaded.orEmpty().filterNot { it.term == term }
                                selected = null
                            }
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun SyncedTerms(
    loaded: List<SyncedLesson>?,
    busy: Boolean,
    onLoad: () -> Unit,
    onSelect: (String) -> Unit,
) {
    CouiSettingsCard {
        CouiPreferenceItem("同步当前课表", summary = "选择日程页「导出日历 (ICS)」后，点「同步到系统日历」。")
        ArrowPreference(
            "查看或清理已同步课表", summary = "仅查看岱宗盒子写入本机系统日历的课程",
            enabled = !busy, onClick = onLoad,
        )
    }
    if (loaded != null) {
        CouiSettingsCard {
            if (loaded.isEmpty()) CouiPreferenceItem("尚未同步课表")
            for ((code, rows) in loaded.groupBy { it.term }.entries.sortedByDescending { it.key }) {
                ArrowPreference(code, { onSelect(code) }, summary = "${rows.size} 条日程", enabled = !busy)
            }
        }
    }
}

private const val PAGE_SIZE = 8

@Composable
private fun SyncedLessons(
    term: String,
    lessons: List<SyncedLesson>,
    busy: Boolean,
    onBack: () -> Unit,
    onConfirmedClear: () -> Unit,
) {
    var page by remember(term) { mutableIntStateOf(0) }
    var confirmClear by remember(term) { mutableStateOf(false) }
    CouiSettingsCard {
        if (confirmClear) {
            CouiPreferenceItem(
                "从系统日历移除这 ${lessons.size} 条课表日程？",
                summary = "仅清理岱宗盒子写入的 $term 学期日程，保留应用内课表。",
            )
            ArrowPreference("确认移除", onConfirmedClear, enabled = !busy)
            ArrowPreference("取消", { confirmClear = false }, enabled = !busy)
            return@CouiSettingsCard
        }
        ArrowPreference("返回学期列表", onBack)
        for (lesson in lessons.drop(page * PAGE_SIZE).take(PAGE_SIZE)) {
            val date = campusDateTimeOf(lesson.start).date
            val clock = "${campusClockText(lesson.start)}–${campusClockText(lesson.end)}"
            CouiPreferenceItem(lesson.title, summary = "$date  $clock  ${lesson.location}")
        }
        if (page > 0) ArrowPreference("上一页", { page-- })
        if ((page + 1) * PAGE_SIZE < lessons.size) ArrowPreference("下一页", { page++ })
        ArrowPreference("清理本学期已同步课表", { confirmClear = true })
    }
}
