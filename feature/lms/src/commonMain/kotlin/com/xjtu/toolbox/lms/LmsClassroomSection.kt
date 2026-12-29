package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 课堂签到传入会话内的 [outcomes]，课堂互动不传。进行中和历史独立加载。 */
@Composable
internal fun LmsClassroomSection(
    source: LmsSource,
    courseId: Int,
    onOpenTask: ((LmsClassroomTask) -> Unit)?,
    outcomes: MutableMap<LmsNumberRollcall, LmsRollcallResult>? = null,
    onAttendance: (() -> Unit)? = null,
) {
    val attendance = outcomes != null
    val classroom = source.classroom ?: return
    if (courseId <= 0) return
    key(source, courseId, attendance) {
        var revision by remember { mutableStateOf(0) }
        val sending = remember { mutableStateOf(false) }
        var success by remember { mutableStateOf<String?>(null) }
        key(revision) {
            // 列表重排移除单行时不取消提交；面板关闭时取消请求，保留未确认状态。
            val scope = rememberCoroutineScope()
            val current = classroomRows {
                if (attendance) classroom.currentRollcalls(courseId) else classroom.ongoingInteractions(courseId)
            }
            val history = classroomRows {
                if (attendance) classroom.rollcalls(courseId) else classroom.interactions(courseId)
            }
            // 学堂新旧部署会把进行中的数字签到分开或混在历史中，同一次只显示一个输入框。
            val pending = history?.getOrNull().orEmpty().filter { it.numberRollcall != null }
            val active = if (pending.isEmpty()) current else Result.success(
                (current?.getOrNull().orEmpty() + pending).distinctBy { it.numberRollcall ?: it },
            )
            val openItem: @Composable (LmsClassroomItem) -> Unit = { item ->
                val action = item.action
                if (action != null) key(action) {
                    when {
                        action.type == "classroom" || action.type == "classroom_exam" -> {
                            RecordSection("测试详情", { classroom.classroomQuizDetail(courseId, action.id) }) {
                                ClassroomQuizInfo(it, classroom, courseId, action.id, onOpenTask)
                            }
                        }
                        action.type == "number_rollcall" && onAttendance != null ->
                            TextLink("输入签到码", onAttendance, contentPadding = TextLinkDefaults.TouchPadding)
                        onOpenTask != null -> classroomTask(courseId, action)?.let { task ->
                            TextLink(task.title, { onOpenTask(task) }, contentPadding = TextLinkDefaults.TouchPadding)
                        }
                    }
                }
            }
            LearningRecordCard {
                success?.let { RecordLine(it, DzhzTheme.colors.accent) }
                ClassroomResult(
                    label = "当前状态",
                    rows = active,
                    empty = if (attendance) "暂无进行中的签到" else "暂无进行中的互动",
                    action = { item ->
                        openItem(item)
                        if (outcomes != null) item.numberRollcall?.let { target ->
                            val submit = classroom.submitNumberRollcall
                            if (submit == null) {
                                val task = classroomTask(courseId, LmsClassroomAction("number_rollcall", target.id))
                                if (onOpenTask != null && task != null) {
                                    PillButton("输入签到码", { onOpenTask(task) }, Modifier.fillMaxWidth(), primary = true)
                                }
                            } else key(target) {
                                NumberRollcallForm(sending.value, outcomes[target]) { digits ->
                                    if (sending.value || !outcomes[target].canSubmit()) return@NumberRollcallForm
                                    sending.value = true
                                    scope.launch {
                                        try {
                                            val result = submit(target, digits)
                                            outcomes[target] = result
                                            if (result == LmsRollcallResult.SUCCESS || result == LmsRollcallResult.ALREADY_ANSWERED) {
                                                success = if (result == LmsRollcallResult.SUCCESS) "签到成功" else "你已签到"
                                                revision++
                                            }
                                        } catch (cancel: CancellationException) {
                                            // PUT 可能已到达学堂，重新打开面板不能直接重试。
                                            outcomes[target] = LmsRollcallResult.UNKNOWN
                                            throw cancel
                                        } catch (_: Exception) {
                                            outcomes[target] = LmsRollcallResult.UNKNOWN
                                        } finally {
                                            sending.value = false
                                        }
                                    }
                                }
                            }
                        }
                    },
                )
            }
            LearningRecordCard {
                ClassroomResult(
                    if (attendance) "我的签到记录" else "本课互动",
                    history?.map { rows -> rows.filter { it.numberRollcall == null } },
                    action = openItem,
                )
            }
            if (!attendance) LearningRecordCard {
                ClassroomResult("随堂测试", classroomRows { classroom.classroomQuizzes(courseId) }, action = openItem)
            }
        }
        PillButton("刷新", {
            if (!sending.value) {
                outcomes?.keys?.filter { it.courseId == courseId }?.forEach { outcomes.remove(it) }
                success = null
                revision++
            }
        }, Modifier.fillMaxWidth(), enabled = !sending.value)
    }
}

/** 任务地址只从课程和业务编号生成，不接受链接、用户标识或签到码。 */
class LmsClassroomTask internal constructor(val title: String, val url: String) {
    companion object {
        /** 课堂内容仅能在学校 HTTPS 页面、统一认证与校方网关之间切换。 */
        fun allowsPage(url: String?): Boolean {
            if (url == null || !url.startsWith("https://")) return false
            val authority = url.drop(8).takeWhile { it !in "/?#" }.removeSuffix(":443").lowercase()
            return authority == "xjtu.edu.cn" || authority.endsWith(".xjtu.edu.cn") &&
                authority.split('.').all { part ->
                    part.isNotEmpty() && part.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
                }
        }
    }
}

internal fun classroomTask(courseId: Int, action: LmsClassroomAction): LmsClassroomTask? {
    if (courseId <= 0 || action.id <= 0) return null
    val (title, path) = when (action.type) {
        "classroom", "classroom_exam" -> "随堂测试" to "quiz/${action.id}/info"
        "vote" -> "课堂投票" to "vote/${action.id}"
        "race_answer" -> "参与抢答" to "student-race-answer/${action.id}"
        "feedback" -> "教学反馈" to "feedback-activity/${action.id}"
        "danmu" -> "课堂弹幕" to "danmu/${action.id}/list"
        "rollcall_history" -> "签到详情" to "rollcall/student-history"
        "number_rollcall" -> "数字签到" to "number-rollcall/${action.id}/answer"
        else -> return null
    }
    return LmsClassroomTask(title, "$LMS_H5_BASE_URL/course/$courseId/$path")
}

private fun LmsRollcallResult?.canSubmit() = this == null || this == LmsRollcallResult.WRONG_CODE

@Composable
private fun NumberRollcallForm(
    sending: Boolean,
    result: LmsRollcallResult?,
    onConfirm: (String) -> Unit,
) {
    var input by remember { mutableStateOf(TextFieldValue()) }
    val code = input.text
    val canEdit = !sending && result.canSubmit()
    val codeError = if (canEdit && result == LmsRollcallResult.WRONG_CODE && code.isEmpty()) {
        "签到码有误，请重新输入。"
    } else null
    LmsRollcallCodeField(
        value = input,
        onValueChange = { input = it },
        enabled = canEdit,
        errorMessage = codeError,
    )
    RecordLine(
        codeError ?: when (result) {
            LmsRollcallResult.DEVICE_IN_USE -> "此设备已用于本次签到，请联系老师。"
            LmsRollcallResult.EXPIRED -> "签到已结束，请刷新记录。"
            LmsRollcallResult.UNKNOWN -> "暂时无法确认签到结果，请先刷新记录。"
            else -> "确认后将向学堂发送签到码和本次安装的随机设备标识。"
        },
        if (codeError != null) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
    )
    PillButton(
        text = if (sending) "正在签到…" else "确认签到",
        modifier = Modifier.fillMaxWidth(),
        primary = true,
        enabled = canEdit && code.length == ROLLCALL_CODE_LENGTH,
        onClick = {
            val digits = input.text
            if (canEdit && digits.length == ROLLCALL_CODE_LENGTH) {
                input = TextFieldValue()
                onConfirm(digits)
            }
        },
    )
}

@Composable
private fun classroomRows(load: suspend () -> List<LmsClassroomItem>): Result<List<LmsClassroomItem>>? =
    produceState<Result<List<LmsClassroomItem>>?>(null) {
        value = try {
            Result.success(load())
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            Result.failure(failure)
        }
    }.value

@Composable
private fun ClassroomResult(
    label: String,
    rows: Result<List<LmsClassroomItem>>?,
    empty: String = "暂无记录",
    action: @Composable (LmsClassroomItem) -> Unit = {},
) {
    var limit by remember { mutableStateOf(5) }
    val items = rows?.getOrNull()
    val summary = DzhzTheme.colors.muted
    RecordTitle(label)
    when {
        rows?.isFailure == true -> RecordLine("暂时无法读取，请刷新重试。", summary)
        items == null -> RecordLine("正在加载…", summary)
        items.isEmpty() -> RecordLine(empty, summary)
        else -> {
            items.take(limit).forEach { item ->
                RecordLine(listOfNotNull(item.title, item.status, item.time?.let(::formatLmsTime)).joinToString(" · "))
                action(item)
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
