package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.UIKitInteropInteractionMode
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.browser.MobileBrowserToolbar
import com.xjtu.toolbox.campus.iosWebVpn
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.rememberShareLink
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import io.github.dzhz.ui.controls.TextLink
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 触摸直接交给网页，不等 Compose 先判断是不是自己的手势，否则滚动、点击都会慢一拍。 */
internal val iosWebInterop = UIKitInteropProperties(
    interactionMode = UIKitInteropInteractionMode.NonCooperative,
    isNativeAccessibilityEnabled = true,
)

/** 内置浏览器。返回先退网页历史，退到头再离开；左边缘侧滑走同一条。 */
@Composable
internal fun IosBrowserPage(context: IosPageContext, route: AppRoute.Browser) {
    val page = viewModel(key = route.id) { IosBrowserModel(context.workspace, route) }
    val dark = LocalIsDarkTheme.current
    val share = rememberShareLink()

    SideEffect { page.onClose = context.back }
    LaunchedEffect(page, dark) { page.useTheme(dark) }
    LaunchedEffect(page) { page.monitor() }
    DisposableEffect(page) { onDispose { page.hidden() } }
    BackHandler(enabled = true) { if (!page.back()) context.back() }

    fun useLink(action: (String) -> Unit) {
        val link = page.currentPublicLink()
        if (link != null) action(link) else showFailure(IosStrings.current.browserLinkNotForwardable)
    }

    Column(Modifier.fillMaxSize().background(DzhzTheme.colors.card)) {
        MobileBrowserToolbar(
            currentUrl = page.url,
            title = page.title,
            vpn = iosWebVpn,
            isWebVpn = page.inWebVpn,
            progress = page.progress,
            desktop = page.desktop,
            siteDark = page.darkChoice,
            onClose = context.back,
            onRefresh = page::refresh,
            onToggleDesktop = page::toggleDesktop,
            onToggleSiteDark = page::toggleDark,
            onShare = { useLink { share(page.shareTitle(it), it) } },
            onAskAgent = if (!iosSettings.agentEnabled) null else { ->
                useLink { link ->
                    val title = page.shareTitle(link)
                    AgentPendingPrompt.set(if (title.isEmpty()) IosStrings.current.browserAboutPage(link) else IosStrings.current.browserAboutPageTitled(title, link), draftOnly = true)
                    context.open(AppRoute.Agent)
                }
            },
            onUseWebVpn = if (page.canUseWebVpn) ({ page.openInWebVpn() }) else null,
            onExternal = { useLink(::openInSafari) },
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            UIKitView(factory = { page.webView }, modifier = Modifier.fillMaxSize(), properties = iosWebInterop)
            val failure = page.failure
            when {
                failure != null -> IosPageBox { IosBrowserProblem(page, failure) }
                page.shown -> Unit
                page.downloading -> IosPageBox { LoadingState(IosStrings.current.browserDownloading, Modifier.fillMaxSize()) }
                page.preparing -> IosPageBox { LoadingState(IosStrings.current.browserOpening, Modifier.fillMaxSize()) }
            }
        }
    }
}

@Composable
private fun IosBrowserProblem(page: IosBrowserModel, failure: IosBrowserFailure) {
    val safari = failure.safari
    val webVpn = failure.webVpn
    ErrorState(
        message = failure.message,
        onRetry = if (failure.retryable) page::refresh else null,
        modifier = Modifier.fillMaxSize(),
        secondaryAction = if (safari == null && webVpn == null) null else {
            {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (webVpn != null) TextLink(text = IosStrings.current.browserOpenInWebvpn, onClick = { page.openInWebVpn(webVpn) })
                    if (safari != null) TextLink(text = IosStrings.current.browserOpenInSafari, onClick = { openInSafari(safari) })
                }
            }
        },
    )
}
