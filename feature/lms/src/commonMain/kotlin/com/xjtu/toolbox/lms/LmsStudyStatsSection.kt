package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LmsStudyStatsSection(source: LmsSource, courseId: Int) {
    val stats = source.studyStats ?: return
    if (courseId <= 0) return
    key(stats, courseId) {
        var expanded by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                text = if (expanded) "收起学习统计" else "学习统计",
                onClick = { expanded = !expanded },
                modifier = Modifier.fillMaxWidth(),
            )
            if (!expanded) return@Column
            Text("数值和单位按学堂原样显示，— 表示未提供。", style = MiuixTheme.textStyles.footnote1)
            StatsResult("个人统计", { stats.studentStats(courseId) }) { record ->
                StatsLine("个人完成度", record.completeness)
                StatsLine("作业比例", record.homeworkRatio)
                StatsLine("考试比例", record.examRatio)
                StatsLine("课程平均", record.courseAverage)
                StatsLine("班级人数", record.studentCount?.toString())
            }
            StatsResult("课程完成度", { stats.myCompleteness(courseId) }) { value ->
                StatsLine("课程页显示的个人完成度", value)
            }
        }
    }
}

@Composable
private fun StatsLine(name: String, value: String?) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, Modifier.weight(1f))
        Text(value ?: "—", color = MiuixTheme.colorScheme.primary)
    }
}

/** 两个接口分开加载、重试，任一失败仍然可以查看另一项。 */
@Composable
private fun <T> StatsResult(label: String, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var result by remember(attempt) { mutableStateOf<Result<T>?>(null) }
    LaunchedEffect(attempt) {
        result = try {
            Result.success(load())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val current = result
    when {
        current == null -> Text("正在加载$label…")
        current.isSuccess -> content(current.getOrThrow())
        else -> {
            val reason = if (current.exceptionOrNull() is UnknownStudyStats) "格式无法识别" else "加载失败"
            TextButton(text = "$label$reason，点击重试", onClick = { attempt++ }, modifier = Modifier.fillMaxWidth())
        }
    }
}
