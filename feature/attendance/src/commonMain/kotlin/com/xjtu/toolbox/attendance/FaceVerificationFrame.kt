package com.xjtu.toolbox.attendance

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.platform.readBundledText
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 学校没有独立的核验 URL。点「打开相机」后，只沿学生端现有入口进入 FaceCheckIn。
 * 不读取凭据、图像或识别结果，不操作核验页的相机、提交和重试按钮。
 */
internal enum class FaceStep { ACCOUNT, OPEN, REQUESTED, ENTERED }

internal fun faceNavigationScript(script: String, target: FaceCheckInTarget, step: FaceStep): String {
    require(!target.web)
    val course = target.course
    // 不把来自课程的原文作为脚本；包括引号、换行、反斜杠在内逐个 UTF-16 码元编码。
    fun literal(value: String) = value.map { "\\u" + it.code.toString(16).padStart(4, '0') }
        .joinToString("", prefix = "'", postfix = "'")
    val title = course?.let { it.name + if (it.courseCode.isBlank()) "" else "（" + it.courseCode + "）" }.orEmpty()
    val hours = course?.hours.orEmpty().takeIf { it.isNotBlank() }?.split('–')?.joinToString("-") {
        if (it.length >= 8) it.take(8) else it.take(5) + ":00"
    }.orEmpty()
    val enteringCourse = course?.takeIf { step == FaceStep.OPEN }
    val fields = if (enteringCourse == null) "" else listOf(title, hours, enteringCourse.classroom, enteringCourse.teacher)
        .joinToString(", ", prefix = ", ") { literal(it) }
    return "($script)('$step', ${course != null}$fields)"
}

/** 仅允许官方核验控件和必要的统一认证页面可见。用户主动选择网页版时不运行定位脚本。 */
@Composable
fun FaceVerificationFrame(
    target: FaceCheckInTarget,
    onClose: () -> Unit,
    onRetry: () -> Unit,
    onAccountChecked: (() -> Unit)? = null,
    pageUrl: () -> String?,
    evaluate: suspend (String) -> String?,
    content: @Composable () -> Unit,
) {
    if (target.web) {
        content()
        return
    }
    var visible by remember(target) { mutableStateOf(false) }
    var failed by remember(target) { mutableStateOf(false) }
    val latestUrl by rememberUpdatedState(pageUrl)
    val runScript by rememberUpdatedState(evaluate)
    val close by rememberUpdatedState(onClose)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var checkAccount by remember(target) { mutableStateOf(onAccountChecked != null) }
    var showingProfile by remember(target) { mutableStateOf(false) }
    LaunchedEffect(target, lifecycle, checkAccount) {
        var step = if (checkAccount) FaceStep.ACCOUNT else FaceStep.OPEN
        var waiting = 0
        val script = try {
            readBundledText("face-navigation.js")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            failed = true
            return@LaunchedEffect
        }
        val scripts = FaceStep.entries.associateWith { faceNavigationScript(script, target, it) }
        while (!failed) {
            if (lifecycle.currentState != Lifecycle.State.RESUMED) {
                delay(300)
                continue
            }
            val url = latestUrl()?.substringBefore('#')?.substringBefore('?').orEmpty()
            val login = url.startsWith("https://login.xjtu.edu.cn/") || url.startsWith("https://cas.xjtu.edu.cn/") ||
                url.startsWith("https://bk-kq.xjtu.edu.cn/sa/auth/cas/") || url.startsWith("https://bk-kq.xjtu.edu.cn/studenth5/login")
            if (login) {
                showingProfile = false
                visible = true
                waiting = 0
                delay(300)
                continue
            }
            if (url == FACE_CHECK_IN_URL) {
                val result = try {
                    withTimeoutOrNull(2_000) { runScript(scripts.getValue(step)) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                when (result) {
                    "account", "ready" -> {
                        showingProfile = result == "account"
                        visible = true
                        if (!showingProfile) step = FaceStep.ENTERED
                        waiting = 0
                        delay(800)
                        continue
                    }
                    "requested" -> step = FaceStep.REQUESTED
                    "closed" -> {
                        close()
                        return@LaunchedEffect
                    }
                    "failed" -> {
                        failed = true
                        return@LaunchedEffect
                    }
                }
            }
            showingProfile = false
            visible = false
            if (++waiting >= 65) failed = true
            delay(250)
        }
    }
    val strings = AttendanceStrings.current
    if (failed) {
        ErrorState(strings.faceVerificationFailed, onRetry, Modifier.fillMaxSize())
        return
    }
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Box(if (visible) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(1.dp).alpha(0f)) { content() }
            if (!visible) LoadingState(strings.faceLoadingCamera, Modifier.fillMaxSize())
        }
        if (checkAccount && showingProfile && onAccountChecked != null) {
            PillButton(strings.faceConfirmAccount, {
                if (showingProfile && lifecycle.currentState == Lifecycle.State.RESUMED) {
                    showingProfile = false
                    visible = false
                    onAccountChecked()
                    checkAccount = false
                }
            }, Modifier.fillMaxWidth().padding(12.dp), primary = true)
        }
    }
}
