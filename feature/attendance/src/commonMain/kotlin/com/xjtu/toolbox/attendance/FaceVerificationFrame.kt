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
private const val servicesTab = "服务" // l10n-ignore 校方页面控件
private const val profileTab = "我的" // l10n-ignore 校方页面控件
private const val homeTab = "首页" // l10n-ignore 校方页面控件
private const val cameraEntry = "人脸签到" // l10n-ignore 校方页面控件
private const val pendingProfile = "学生身份加载中" // l10n-ignore 校方页面文案

internal enum class FaceStep { ACCOUNT, OPEN, REQUESTED, ENTERED }

internal fun faceNavigationScript(target: FaceCheckInTarget, step: FaceStep): String {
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
    val tab = when {
        step == FaceStep.ACCOUNT -> profileTab
        course == null -> servicesTab
        else -> homeTab
    }
    return """
        (() => {
          if (location.origin !== 'https://bk-kq.xjtu.edu.cn' || location.pathname !== '/studenth5/student/home') return 'wait';
          const face = document.querySelector('main.portal .face-page');
          if (face) {
            if (${step == FaceStep.OPEN || step == FaceStep.ACCOUNT}) return 'failed';
            if (!!face.querySelector('.checkin-header') !== ${course != null}) return 'failed';
            if (!face.querySelector('.camera video') || !face.querySelector('.actions')) return 'wait';
            const header = face.querySelector(':scope > header');
            if (header && !header.hidden) header.hidden = true;
            return 'ready';
          }
          if (${step == FaceStep.ENTERED}) return 'closed';
          if (${step == FaceStep.REQUESTED}) return 'wait';
          const text = el => (el?.textContent || '').trim();
          const button = (root, selector, title) => {
            const matches = Array.from(root.querySelectorAll(selector)).filter(el => text(el) === title);
            return matches.length === 1 && !matches[0].disabled ? matches[0] : null;
          };
          const tab = button(document, 'main.portal > nav > button', '$tab');
          if (!tab) return 'wait';
          if (!tab.classList.contains('active')) { tab.click(); return 'wait'; }
          if (${step == FaceStep.ACCOUNT}) {
            const profile = document.querySelector('main.portal .mine-page .profile-top');
            const id = text(profile?.querySelector('small'));
            return id && id !== '$pendingProfile' && text(profile.querySelector('strong')) ? 'account' : 'wait';
          }
          let open;
          if (${course == null}) {
            open = button(document, 'main.portal .service-page .quick > button', '$cameraEntry');
          } else {
            const courses = document.querySelectorAll('main.portal .today-course-list > article.course-card');
            if (!courses.length) return 'wait';
            const matches = Array.from(courses).filter(el => {
              const when = text(el.querySelector('.course-info p')).replace(/\s/g, '');
              const room = text(el.querySelector('.course-info p:last-child'));
              const time = ${literal(if (enteringCourse != null) hours else "")};
              const expectedRoom = ${literal(enteringCourse?.classroom.orEmpty())};
              const teacher = ${literal(enteringCourse?.teacher.orEmpty())};
              return text(el.querySelector('.course-head strong')) === ${literal(if (enteringCourse != null) title else "")} &&
                (!time || when.endsWith(time)) && (!expectedRoom || room === expectedRoom) &&
                (!teacher || text(el.querySelector('.course-head small')) === teacher);
            });
            if (matches.length !== 1) return 'failed';
            open = button(matches[0], 'footer .face-actions > button', '$cameraEntry');
          }
          if (!open) return 'wait';
          open.click();
          return 'requested';
        })()
    """.trimIndent()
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
        val scripts = FaceStep.entries.associateWith { faceNavigationScript(target, it) }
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
                    "failed" -> failed = true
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
