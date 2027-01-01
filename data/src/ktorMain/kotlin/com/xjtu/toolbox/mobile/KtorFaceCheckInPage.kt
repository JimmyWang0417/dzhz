package com.xjtu.toolbox.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.dzhz.ui.page.LocalPageVisible
import com.xjtu.toolbox.agent.PidaiHideOrb
import com.xjtu.toolbox.account.attendanceSite
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.FACE_CHECK_IN_URL
import com.xjtu.toolbox.attendance.FaceCheckInContent
import com.xjtu.toolbox.attendance.FaceCheckInTarget
import com.xjtu.toolbox.attendance.FaceVerificationFrame
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.data.l10n.DataStrings
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalIsDarkTheme

/** 课程、时段和流水由公共考勤界面展示，只有用户进入核验时才创建隔离的内嵌浏览器会话。 */
@Composable
internal fun KtorFaceCheckInPage(context: KtorPageContext) {
    PidaiHideOrb()
    if (context.isDemo) {
        return KtorNoDemoPage(AttendanceStrings.current.faceTitle, context)
    }
    if (context.workspace.accountType != AccountType.UNDERGRADUATE) {
        LaunchedEffect(Unit) { context.back() }
        return
    }
    KtorSiteGate(context, LoginType.ATTENDANCE) { workspace ->
        val source = remember(workspace) {
            AppAttendanceSource(workspace.accounts.attendanceSite(workspace.epoch))
        }
        FaceCheckInContent(
            source = source,
            onBack = context.back,
        ) { target, onClose ->
            val attempt = remember(workspace, target) { mutableIntStateOf(0) }
            key(workspace, target, attempt.intValue) {
                KtorFaceVerification(workspace, target, onClose, onRetry = { attempt.intValue++ })
            }
        }
    }
}

@Composable
private fun KtorFaceVerification(
    workspace: KtorWorkspace,
    target: FaceCheckInTarget,
    onClose: () -> Unit,
    onRetry: () -> Unit,
) {
    val handle = remember(workspace, target) {
        workspace.platform.browser.createFaceCheckInController(
            entry = FACE_CHECK_IN_URL,
            epoch = workspace.epoch,
            accountId = workspace.accountId,
        )
    }
    if (!workspace.isCurrent() || !handle.current()) {
        return KtorPageBox {
            ErrorState(DataStrings.current.ktorAccountSwitched, onRetry = null, modifier = Modifier.fillMaxSize())
        }
    }
    val failure = handle.failure
    if (failure != null) {
        return KtorPageBox { ErrorState(failure, onRetry = onRetry, modifier = Modifier.fillMaxSize()) }
    }
    val dark = LocalIsDarkTheme.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = LocalPageVisible.current
    LaunchedEffect(handle, handle.attempt, handle.bounds.isEmpty) {
        if (!handle.bounds.isEmpty) handle.show()
    }
    LaunchedEffect(handle, handle.bounds, dark) { handle.updateArea(dark) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { handle.setFaceVisible(visible.value) }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { handle.setFaceVisible(false) }
    LaunchedEffect(handle, visible.value, lifecycle) {
        handle.setFaceVisible(visible.value && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(handle) {
        onDispose {
            handle.setFaceVisible(false)
            handle.close()
        }
    }
    Box(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) {
        FaceVerificationFrame(
            target = target,
            onClose = onClose,
            onRetry = onRetry,
            pageUrl = { handle.url },
            evaluate = { script -> if (target.web) null else handle.evaluateFaceScript(script) },
        ) {
            Box(
                Modifier.fillMaxSize().onGloballyPositioned { coords ->
                    handle.bounds = coords.boundsInWindow()
                },
            )
        }
        if (target.web && !handle.shown) {
            KtorPageBox {
                LoadingState(AttendanceStrings.current.faceLoadingCamera, Modifier.fillMaxSize())
            }
            ProgressLine(handle.progress, Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
    val dataStrings = DataStrings.current
    RoundDialog(
        show = handle.cameraConfirming,
        title = dataStrings.ktorFaceCameraDialogTitle,
        summary = dataStrings.ktorFaceCameraDialogBody(KtorFaceCheckInPolicy.HOST),
        onDismissRequest = { handle.decideFaceCamera(false) },
    ) {
        DialogButtons(
            confirm = dataStrings.ktorFaceCameraAllowOnce,
            onConfirm = { handle.decideFaceCamera(true) },
            cancel = dataStrings.ktorCancel,
            onCancel = { handle.decideFaceCamera(false) },
        )
    }
}
