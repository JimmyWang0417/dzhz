package com.xjtu.toolbox.lms

import io.github.dzhz.ui.controls.ButtonPhase
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.lms.l10n.LmsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.surface.AppInsetColor
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.SemanticColors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** 课堂签到传入会话内的 [outcomes]，课堂互动不传。进行中和历史独立加载。 */
@Composable
internal fun LmsClassroomSection(
    source: LmsSource,
    courseId: Int,
    onOpenTask: ((LmsClassroomTask) -> Unit)?,
    onOpenUrl: ((String) -> Unit)?,
    outcomes: MutableMap<LmsNumberRollcall, LmsRollcallResult>? = null,
    onAttendance: (() -> Unit)? = null,
) {
    val attendance = outcomes != null
    val classroom = source.classroom ?: return
    if (courseId <= 0) return
    val strings = LmsStrings.current
    val common = CommonStrings.current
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
                            RecordSection(strings.classroomQuizDetail, { classroom.classroomQuizDetail(courseId, action.id) }) {
                                ClassroomQuizInfo(it, classroom, courseId, action.id, onOpenTask)
                            }
                        }
                        action.type == "number_rollcall" && onAttendance != null ->
                            TextLink(strings.classroomEnterRollcallCode, onAttendance, contentPadding = TextLinkDefaults.TouchPadding)
                        onOpenTask != null -> classroomTask(courseId, action)?.let { task ->
                            TextLink(task.title, { onOpenTask(task) }, contentPadding = TextLinkDefaults.TouchPadding)
                        }
                    }
                }
            }
            LearningRecordCard {
                success?.let { NoticeBar(it, tone = NoticeTone.Success) }
                ClassroomResult(
                    label = strings.classroomCurrentStatus,
                    rows = active,
                    empty = if (attendance) strings.classroomRollcallNone else strings.classroomInteractionNone,
                    highlight = true,
                    action = { item ->
                        openItem(item)
                        if (outcomes != null) item.numberRollcall?.let { target ->
                            val submit = classroom.submitNumberRollcall
                            if (submit == null) {
                                val task = classroomTask(courseId, LmsClassroomAction("number_rollcall", target.id))
                                if (onOpenTask != null && task != null) {
                                    PillButton(strings.classroomEnterRollcallCode, { onOpenTask(task) }, Modifier.fillMaxWidth(), primary = true)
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
                                                success = if (result == LmsRollcallResult.SUCCESS) strings.classroomRollcallSuccess else strings.classroomRollcallAlready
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
                    if (attendance) strings.classroomMyRollcalls else strings.classroomInteractions,
                    history?.map { rows -> rows.filter { it.numberRollcall == null } },
                    action = openItem,
                )
            }
            if (!attendance) LearningRecordCard {
                ClassroomResult(strings.classroomQuizzesTitle, classroomRows { classroom.classroomQuizzes(courseId) }, action = openItem)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(common.refresh, {
                if (!sending.value) {
                    outcomes?.keys?.filter { it.courseId == courseId }?.forEach { outcomes.remove(it) }
                    success = null
                    revision++
                }
            }, Modifier.weight(1f), enabled = !sending.value)
            if (onOpenUrl != null) {
                PillButton(strings.classroomOpenWeb, {
                    if (!sending.value) onOpenUrl(courseToolsUrl(source.siteUrl, courseId))
                }, Modifier.weight(1f), enabled = !sending.value)
            }
        }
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
    val s = LmsStrings.of(AppLocale.current)
    val (title, path) = when (action.type) {
        "classroom", "classroom_exam" -> s.classroomQuizzesTitle to "quiz/${action.id}/info"
        "vote" -> s.classroomTaskVote to "vote/${action.id}"
        "race_answer" -> s.classroomTaskRaceAnswer to "student-race-answer/${action.id}"
        "feedback" -> s.classroomTaskFeedback to "feedback-activity/${action.id}"
        "danmu" -> s.classroomTaskDanmu to "danmu/${action.id}/list"
        "rollcall_history" -> s.classroomTaskRollcallHistory to "rollcall/student-history"
        "number_rollcall" -> s.classroomTaskNumberRollcall to "number-rollcall/${action.id}/answer"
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
    val strings = LmsStrings.current
    var input by remember { mutableStateOf(TextFieldValue()) }
    val code = input.text
    val canEdit = !sending && result.canSubmit()
    val codeError = if (canEdit && result == LmsRollcallResult.WRONG_CODE && code.isEmpty()) {
        strings.rollcallWrongCode
    } else null
    Column(Modifier.fillMaxWidth().padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LmsRollcallCodeField(
            value = input,
            onValueChange = { input = it },
            enabled = canEdit,
            errorMessage = codeError,
        )
        RecordLine(
            codeError ?: when (result) {
                LmsRollcallResult.DEVICE_IN_USE -> strings.rollcallDeviceInUse
                LmsRollcallResult.EXPIRED -> strings.rollcallExpired
                LmsRollcallResult.UNKNOWN -> strings.rollcallUnknown
                else -> strings.rollcallDeviceHint
            },
            if (codeError != null) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
        )
        PillButton(
            text = strings.rollcallConfirm,
            modifier = Modifier.fillMaxWidth(),
            primary = true,
            enabled = sending || canEdit && code.length == ROLLCALL_CODE_LENGTH,
            phase = if (sending) ButtonPhase.Busy else ButtonPhase.Idle,
            busyText = strings.rollcallSubmitting,
            onClick = {
                val digits = input.text
                if (canEdit && digits.length == ROLLCALL_CODE_LENGTH) {
                    input = TextFieldValue()
                    onConfirm(digits)
                }
            },
        )
    }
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
    empty: String = LmsStrings.current.emptyRecords,
    highlight: Boolean = false,
    action: @Composable (LmsClassroomItem) -> Unit = {},
) {
    val strings = LmsStrings.current
    val semantic = SemanticColors.current
    var limit by remember { mutableStateOf(5) }
    val items = rows?.getOrNull()
    val colors = DzhzTheme.colors
    RecordTitle(label)
    when {
        rows?.isFailure == true -> ErrorState(strings.classroomLoadFailedRetry, compact = true)
        items == null -> Row(
            Modifier.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LoadingArc(size = 16.dp, color = colors.accent)
            Text(strings.loadingDots, color = colors.muted, style = DzhzTheme.type.small)
        }
        items.isEmpty() -> Row(
            Modifier
                .fillMaxWidth()
                .clip(ContinuousRoundedShape(Corners.Block))
                .background(AppInsetColor)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Dot(colors.muted.copy(alpha = 0.45f), size = 6.dp)
            Text(empty, color = colors.muted, style = DzhzTheme.type.small)
        }
        else -> {
            items.take(limit).forEach { item ->
                val titleLine = listOfNotNull(item.title, item.status).joinToString(" · ")
                val timeLine = item.time?.let(::formatLmsTime)
                val dotColor = if (highlight) colors.accent else semantic.success.foreground
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(ContinuousRoundedShape(Corners.Block))
                        .background(if (highlight) colors.accent.copy(alpha = 0.08f) else AppInsetColor)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Dot(dotColor, size = 7.dp)
                        Text(titleLine, Modifier.weight(1f), style = DzhzTheme.type.body, fontWeight = FontWeight.Medium)
                    }
                    if (!timeLine.isNullOrBlank()) {
                        Text(timeLine, style = DzhzTheme.type.note, color = colors.muted)
                    }
                    action(item)
                }
            }
            if (items.size > limit) TextLink(
                text = strings.showMore,
                onClick = { limit += 10 },
                modifier = Modifier.fillMaxWidth(),
                contentPadding = TextLinkDefaults.TouchPadding,
            )
        }
    }
}
