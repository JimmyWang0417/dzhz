package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.attendance.FACE_CHECK_IN_URL
import com.xjtu.toolbox.attendance.FaceCheckInContent
import com.xjtu.toolbox.attendance.FaceCheckInTarget
import com.xjtu.toolbox.attendance.FaceVerificationFrame
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.campus.attendanceRecords
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** 课程、时段和流水由公共考勤界面展示，只有用户进入核验时才创建 WebKit。 */
@Composable
internal fun IosFaceCheckInPage(context: IosPageContext) {
    if (context.demo != null || context.session?.accountType != AccountType.UNDERGRADUATE) {
        return IosNoDemoPage(IosStrings.current.faceCheckInTitle, context)
    }
    IosSiteGate(context, LoginType.ATTENDANCE) { session ->
        FaceCheckInContent(
            source = remember(session) { session.attendanceRecords(onChanged = IosSignals::scheduleChanged) },
            onBack = context.back,
        ) { target, onClose ->
            val attempt = remember(context.workspace, target) { mutableIntStateOf(0) }
            key(context.workspace, target, attempt.intValue) {
                IosFaceVerification(context.workspace, target, onClose, onRetry = { attempt.intValue++ })
            }
        }
    }
}

@Composable
private fun IosFaceVerification(workspace: IosWorkspace, target: FaceCheckInTarget, onClose: () -> Unit, onRetry: () -> Unit) {
    val owner = remember {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    val page = viewModel(viewModelStoreOwner = owner) {
        IosBrowserModel(workspace, AppRoute.Browser(FACE_CHECK_IN_URL), faceCheckIn = true)
    }
    SideEffect { page.onClose = onClose }
    LaunchedEffect(page) { page.monitor() }
    DisposableEffect(owner) {
        onDispose {
            page.hidden()
            owner.viewModelStore.clear()
        }
    }
    val failure = page.failure
    val strings = IosStrings.current
    if (failure != null) {
        return IosPageBox { ErrorState(failure.message, onRetry = if (failure.retryable) onRetry else null) }
    }
    if (page.preparing) {
        return IosPageBox { LoadingState(strings.faceCheckInPreparing, Modifier.fillMaxSize()) }
    }
    Box(Modifier.fillMaxSize()) {
        FaceVerificationFrame(
            target = target,
            onClose = onClose,
            onRetry = onRetry,
            pageUrl = { page.webView.URL?.absoluteString },
            evaluate = { script -> if (target.web) null else page.evaluateFaceNavigation(script) },
        ) {
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { page.faceVisibility(true) }
            LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page.faceVisibility(false) }
            DisposableEffect(page) { onDispose { page.faceVisibility(false) } }
            UIKitView(factory = { page.webView }, modifier = Modifier.fillMaxSize(), properties = iosWebInterop)
        }
        if (target.web && !page.shown) IosPageBox {
            LoadingState(strings.faceCheckInPreparing, Modifier.fillMaxSize())
        }
    }
}

/** 和相机共用当前账号、前台、已提交的学生页检查，登录页不执行核验导航。 */
private suspend fun IosBrowserModel.evaluateFaceNavigation(script: String): String? {
    if (!canRequestFaceCamera()) return null
    return suspendCancellableCoroutine { waiting ->
        if (!waiting.isActive) return@suspendCancellableCoroutine
        webView.evaluateJavaScript(script) { value, error ->
            if (waiting.isActive) {
                waiting.resume(if (error == null && canRequestFaceCamera()) value as? String else null)
            }
        }
    }
}
