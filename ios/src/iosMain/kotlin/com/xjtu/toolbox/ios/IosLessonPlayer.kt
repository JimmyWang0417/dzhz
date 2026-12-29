package com.xjtu.toolbox.ios

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.ios.l10n.IosStrings
import com.xjtu.toolbox.lms.LmsClassroomTask
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState

/** 不向浏览器路由压栈。任务结束立即清理 WebKit、媒体和回调，下一次打开重新获取会话。 */
@Composable
internal fun IosLessonPlayer(workspace: IosWorkspace, task: LmsClassroomTask, close: () -> Unit) {
    val owner = remember(workspace, task) {
        object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
    }
    val player = viewModel(viewModelStoreOwner = owner) {
        IosBrowserModel(workspace, AppRoute.Browser(task.url)).apply {
            pageFilter = LmsClassroomTask.Companion::allowsPage
        }
    }
    SideEffect { player.onClose = close }
    LaunchedEffect(player) { player.monitor() }
    DisposableEffect(owner) {
        onDispose {
            player.hidden()
            owner.viewModelStore.clear()
        }
    }
    Box(Modifier.fillMaxSize()) {
        UIKitView(factory = { player.webView }, modifier = Modifier.fillMaxSize(), properties = iosWebInterop)
        val failure = player.failure
        when {
            failure != null -> IosPageBox {
                ErrorState(failure.message, onRetry = if (failure.retryable) player::refresh else null)
            }
            !player.shown -> IosPageBox { LoadingState(IosStrings.current.classroomLoadingContent, Modifier.fillMaxSize()) }
        }
    }
}
