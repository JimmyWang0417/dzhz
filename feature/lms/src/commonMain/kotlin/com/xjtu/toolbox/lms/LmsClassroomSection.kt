package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 展开时才请求，刷新后重新核对。进行中和历史独立加载，单个接口异常不隐藏另一项。 */
@Composable
internal fun LmsClassroomSection(source: LmsSource, courseId: Int, onOpenUrl: ((String) -> Unit)?) {
    val classroom = source.classroom ?: return
    if (courseId <= 0) return
    key(source, courseId) {
        var tab by remember { mutableStateOf<String?>(null) }
        var revision by remember { mutableStateOf(0) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (label in listOf("课堂签到", "课堂互动")) {
                    TextButton(
                        text = if (tab == label) "收起$label" else label,
                        onClick = { tab = label.takeUnless { tab == label } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            val selected = tab ?: return@Column
            val attendance = selected == "课堂签到"
            key(selected, revision) {
                ClassroomResult("当前状态") {
                    if (attendance) {
                        val active = classroom.rollcallOngoing(courseId)
                        listOf(LmsClassroomItem(if (active) "有进行中的签到" else "暂无进行中的签到"))
                    } else classroom.ongoingInteractions(courseId)
                }
                ClassroomResult(if (attendance) "我的签到记录" else "本课互动") {
                    if (attendance) classroom.rollcalls(courseId) else classroom.interactions(courseId)
                }
            }
            if (onOpenUrl != null) {
                Text("请在思源学堂选择本课程，亲自完成签到或作答。", style = MiuixTheme.textStyles.footnote1)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(text = "刷新", onClick = { revision++ }, modifier = Modifier.weight(1f))
                if (onOpenUrl != null) TextButton(
                    text = "打开思源学堂",
                    onClick = { onOpenUrl("${source.siteUrl}/user/index") },
                    modifier = Modifier.weight(1f),
                )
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
    Text(label, style = MiuixTheme.textStyles.body1)
    when {
        failed -> Text("暂时无法读取，请刷新或到学堂查看。")
        items == null -> Text("正在加载…")
        items.isEmpty() -> Text("暂无记录")
        else -> {
            items.take(limit).forEach { item ->
                Text(listOfNotNull(item.title, item.status, item.time).joinToString(" · "), style = MiuixTheme.textStyles.body2)
            }
            if (items.size > limit) TextButton(text = "显示更多", onClick = { limit += 10 })
        }
    }
}
