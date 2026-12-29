package com.xjtu.toolbox.lms

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 课堂签到传入会话内的 [outcomes]，课堂互动不传。进行中和历史独立加载。 */
@Composable
internal fun LmsClassroomSection(
    source: LmsSource,
    courseId: Int,
    onOpenUrl: ((String) -> Unit)?,
    outcomes: MutableMap<LmsNumberRollcall, LmsRollcallResult>? = null,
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
                val url = item.action?.let { classroomActionUrl(courseId, it) }
                if (onOpenUrl != null && url != null) {
                    TextLink("在学堂打开", { onOpenUrl(url) }, contentPadding = TextLinkDefaults.TouchPadding)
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
                                val url = classroomActionUrl(courseId, LmsClassroomAction("number_rollcall", target.id))
                                if (onOpenUrl != null && url != null) {
                                    TextLink("去学堂签到", { onOpenUrl(url) }, contentPadding = TextLinkDefaults.TouchPadding)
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
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("刷新", {
                if (!sending.value) {
                    outcomes?.keys?.filter { it.courseId == courseId }?.forEach { outcomes.remove(it) }
                    success = null
                    revision++
                }
            }, Modifier.weight(1f), enabled = !sending.value)
            if (onOpenUrl != null) PillButton("在学堂查看", {
                val path = if (attendance) "rollcall/student-history" else "interactions"
                onOpenUrl("$LMS_H5_BASE_URL/course/$courseId/$path")
            }, Modifier.weight(1f), enabled = !sending.value)
        }
    }
}

internal fun classroomActionUrl(courseId: Int, action: LmsClassroomAction): String? {
    if (courseId <= 0 || action.id <= 0) return null
    val path = when (action.type) {
        "classroom" -> "quiz/${action.id}/info"
        "vote" -> "vote/${action.id}"
        "race_answer" -> "student-race-answer/${action.id}"
        "feedback" -> "feedback-activity/${action.id}"
        "danmu" -> "danmu/${action.id}/list"
        "number_rollcall" -> "number-rollcall/${action.id}/answer"
        else -> return null
    }
    return "$LMS_H5_BASE_URL/course/$courseId/$path"
}

private fun LmsRollcallResult?.canSubmit() = this == null || this == LmsRollcallResult.WRONG_CODE

@Composable
private fun NumberRollcallForm(
    sending: Boolean,
    result: LmsRollcallResult?,
    onConfirm: (String) -> Unit,
) {
    var code by remember { mutableStateOf("") }
    val canEdit = !sending && result.canSubmit()
    TextField(
        value = code,
        onValueChange = { input ->
            if (input.length <= 4 && input.all { it in '0'..'9' }) {
                code = input
            }
        },
        label = "4 位签到码",
        modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        enabled = canEdit,
    )
    RecordLine(
        when (result) {
            LmsRollcallResult.WRONG_CODE if code.isEmpty() -> "签到码有误，请重新输入。"
            LmsRollcallResult.DEVICE_IN_USE -> "此设备已用于本次签到，请联系老师。"
            LmsRollcallResult.EXPIRED -> "签到已结束，请刷新记录。"
            LmsRollcallResult.UNKNOWN -> "暂时无法确认签到结果，请先刷新记录。"
            else -> "确认后将向学堂发送签到码和本次安装的随机设备标识。"
        },
        DzhzTheme.colors.muted,
    )
    PillButton(
        text = if (sending) "正在签到…" else "确认签到",
        modifier = Modifier.fillMaxWidth(),
        primary = true,
        enabled = canEdit && code.length == 4,
        onClick = {
            if (canEdit && code.length == 4) {
                val digits = code
                code = ""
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
        rows?.isFailure == true -> RecordLine("暂时无法读取，请刷新或到学堂查看。", summary)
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
