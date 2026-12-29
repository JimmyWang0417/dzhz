package com.xjtu.toolbox.ios

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.campus.IosCampusSession
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 外壳交给每一页的东西。 */
@Stable
internal class IosPageContext(
    val workspace: IosWorkspace,
    val bulletins: IosBulletins,
    val back: () -> Unit,
    /** 打开一页。网页也走它（[AppRoute.Browser] 用内置浏览器），要交给 Safari 时才用 [openInSafari]。 */
    val open: (AppRoute) -> Unit,
) {
    val session: IosCampusSession? get() = workspace.session
    val demo: DemoScheduleHost? get() = workspace.demo

    fun openWeb(url: String) {
        if (url.isNotBlank()) open(AppRoute.Browser(url))
    }
}

/**
 * 进页面前先把它要的站点登好。登录只发一次，失败停在这里等用户点「重试」，绝不自动再来。
 * 已经登过的站点直接画内容。演示账号不会走到这里（各页先判断 `demo`）。
 */
@Composable
internal fun IosSiteGate(
    context: IosPageContext,
    type: LoginType,
    content: @Composable (IosCampusSession) -> Unit,
) {
    val session = context.session
    if (session == null) {
        IosPageBox { ErrorState(message = IosStrings.current.pageCtxLoginRequired(type.label), onRetry = null, modifier = Modifier.fillMaxSize()) }
        return
    }
    var attempt by remember(session, type) { mutableIntStateOf(0) }
    var ready by remember(session, type) { mutableStateOf(session.isSiteReady(type)) }
    var failure by remember(session, type) { mutableStateOf<SiteLoginGateResult?>(null) }
    LaunchedEffect(session, type, attempt) {
        if (ready) return@LaunchedEffect
        failure = null
        val result = session.login(type)
        if (result.ok) ready = true else failure = result
    }
    val failed = failure
    when {
        ready -> content(session)
        failed != null -> IosPageBox {
            ErrorState(
                title = IosStrings.current.pageCtxLoginFailed(type.label),
                message = failed.error.orEmpty(),
                onRetry = { attempt++ },
                modifier = Modifier.fillMaxSize(),
            )
        }
        else -> IosPageBox { LoadingState(IosStrings.current.pageCtxLoggingIn(type.label), Modifier.fillMaxSize()) }
    }
}

/** 登录前的占位页自己画底色，深色下不会透出别的东西。 */
@Composable
internal fun IosPageBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(DzhzTheme.colors.card)) { content() }
}
