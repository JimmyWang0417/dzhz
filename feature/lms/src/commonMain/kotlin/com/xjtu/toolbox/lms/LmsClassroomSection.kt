package com.xjtu.toolbox.lms

import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 课堂签到（[attendance]）或课堂互动。进行中和历史独立加载，单个接口异常不隐藏另一项；刷新后重新核对。 */
@Composable
internal fun LmsClassroomSection(source: LmsSource, courseId: Int, attendance: Boolean, onOpenUrl: ((String) -> Unit)?) {
    val classroom = source.classroom ?: return
    if (courseId <= 0) return
    key(source, courseId, attendance) {
        var revision by remember { mutableStateOf(0) }
        key(revision) {
            LearningRecordCard {
                ClassroomResult("当前状态") {
                    if (attendance) {
                        val active = classroom.rollcallOngoing(courseId)
                        listOf(LmsClassroomItem(if (active) "有进行中的签到" else "暂无进行中的签到"))
                    } else classroom.ongoingInteractions(courseId)
                }
            }
            LearningRecordCard {
                ClassroomResult(if (attendance) "我的签到记录" else "本课互动") {
                    if (attendance) classroom.rollcalls(courseId) else classroom.interactions(courseId)
                }
            }
        }
        if (onOpenUrl != null) {
            Text(
                "请在思源学堂选择本课程，亲自完成签到或作答。",
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ExtraAction("刷新", Modifier.weight(1f)) { revision++ }
            if (onOpenUrl != null) ExtraAction("打开思源学堂", Modifier.weight(1f)) {
                onOpenUrl("${source.siteUrl}/user/index")
            }
        }
    }
}

@Composable
private fun ClassroomResult(label: String, load: suspend () -> List<LmsClassroomItem>) {
    var rows by remember { mutableStateOf<List<LmsClassroomItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var limit by remember { mutableStateOf(5) }
    LaunchedEffect(Unit) {
        try {
            rows = load()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failed = true
        }
    }
    val items = rows
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    RecordTitle(label)
    when {
        failed -> RecordLine("暂时无法读取，请刷新或到学堂查看。", summary)
        items == null -> RecordLine("正在加载…", summary)
        items.isEmpty() -> RecordLine("暂无记录", summary)
        else -> {
            items.take(limit).forEach { item ->
                RecordLine(listOfNotNull(item.title, item.status, item.time).joinToString(" · "))
            }
            if (items.size > limit) TextLink(
                text = "显示更多",
                onClick = { limit += 10 },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = TextLinkDefaults.TouchPadding,
            )
        }
    }
}
