package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.attendance.FACE_CHECK_IN_URL
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.platform.BackHandler

/** 只在专用考勤路由创建 WebKit 页面。学校在本页核验身份、网络及活体，不导出相机内容。 */
@Composable
internal fun IosFaceCheckInPage(context: IosPageContext) {
    val strings = IosStrings.current
    if (context.demo != null || context.session?.accountType != AccountType.UNDERGRADUATE) {
        return IosNoDemoPage(strings.faceCheckInTitle, context)
    }
    val page = viewModel(key = AppRoute.FaceCheckIn.id) {
        IosBrowserModel(context.workspace, AppRoute.Browser(FACE_CHECK_IN_URL), faceCheckIn = true)
    }
    SideEffect { page.onClose = context.back }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { page.faceVisibility(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { page.faceVisibility(false) }
    LaunchedEffect(page) { page.monitor() }
    DisposableEffect(page) { onDispose { page.hidden() } }
    BackHandler(enabled = true, onBack = context.back)
    PageScaffold(title = strings.faceCheckInTitle, onBack = context.back) { frame ->
        Box(Modifier.fillMaxSize().padding(top = frame.top)) {
            UIKitView(factory = { page.webView }, modifier = Modifier.fillMaxSize(), properties = iosWebInterop)
            val failure = page.failure
            when {
                failure != null -> IosPageBox {
                    ErrorState(failure.message, onRetry = if (failure.retryable) page::refresh else null)
                }
                !page.shown -> IosPageBox { LoadingState(strings.faceCheckInPreparing, Modifier.fillMaxSize()) }
            }
        }
    }
}
