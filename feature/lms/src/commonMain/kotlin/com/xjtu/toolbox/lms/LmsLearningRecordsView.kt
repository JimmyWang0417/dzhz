package com.xjtu.toolbox.lms

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.ui.components.AppCardColor
import kotlin.coroutines.cancellation.CancellationException
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun LmsRecentCourses(source: LmsSource, onOpenCourse: (LmsCourseSummary) -> Unit) {
    if (!source.supportsLearningRecords) return
    key(source) {
        LearningRecordCard {
            RecordSection("最近访问的课程", source::recentCourses) { courses ->
                if (courses.isEmpty()) Text("还没有访问记录")
                for (course in courses) {
                    Text(
                        course.name,
                        modifier = Modifier.fillMaxWidth().clickable { onOpenCourse(course) }.padding(vertical = 12.dp),
                        color = MiuixTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
internal fun LmsVideoLearningRecords(source: LmsSource, activity: LmsActivity) {
    if (!source.supportsLearningRecords || activity.id <= 0) return
    val online = activity.type == LmsActivityType.ONLINE_VIDEO
    if (!online && activity.type != LmsActivityType.LESSON) return
    key(source, activity.id, online) {
        LearningRecordCard {
            RecordSection("课件小测", { source.coursewareQuizzes(activity.id, online) }) { quizzes ->
                if (quizzes.isEmpty()) Text("暂无课件小测")
                quizzes.forEachIndexed { index, quiz ->
                    key(quiz.id) {
                        val title = quiz.title.ifBlank { "小测 ${index + 1}" }
                        val time = quiz.timeSeconds?.let { "${videoTime(it)} · " }.orEmpty()
                        Text(time + title, Modifier.padding(top = 8.dp))
                        RecordSection("我的提交", { source.quizSubmission(quiz.id, online) }) { submission ->
                            if (submission == null) {
                                Text("暂无提交记录")
                            } else {
                                Text(submission.submittedAt?.let { "提交于 ${formatLmsTime(it)}" } ?: "已提交")
                                submission.score?.let { Text("得分 $it") }
                                submission.answer?.let { Text("我的回答 · $it") }
                            }
                        }
                    }
                }
            }
            if (online) {
                RecordSection("未看片段", { source.unplayedSegments(activity.id) }) { segments ->
                    if (segments.isEmpty()) Text("没有未看片段")
                    for (segment in segments) {
                        Text("${videoTime(segment.startSeconds)} – ${videoTime(segment.endSeconds)}")
                    }
                }
            }
        }
    }
}

private fun videoTime(seconds: Int) = "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"

@Composable
internal fun LearningRecordCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
        colors = CardDefaults.defaultColors(color = AppCardColor),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) { content() }
    }
}

/** 按需展开，分别加载。未点开的小测不逐条请求提交记录，收起时取消加载协程，不再展示结果。已发出的阻塞式 HTTP 调用可能继续至返回或超时。 */
@Composable
internal fun <T> RecordSection(title: String, load: suspend () -> T, content: @Composable (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val colors = MiuixTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 12.dp)) {
        Text(title, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(if (expanded) "收起" else "查看", color = colors.primary, fontSize = 14.sp)
    }
    if (expanded) {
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
        val value = result
        when {
            value == null -> Text("正在加载…", color = colors.onSurfaceVariantSummary)
            value.isFailure -> Text(
                "加载失败，点击重试",
                modifier = Modifier.fillMaxWidth().clickable { attempt++ }.padding(vertical = 12.dp),
                color = colors.primary,
            )
            else -> content(value.getOrThrow())
        }
    }
}
