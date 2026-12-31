package com.xjtu.toolbox.main

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showFailure
import io.github.dzhz.ui.background.pageBackgroundColor
import io.github.dzhz.ui.controls.BackButton
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * 页面里登录失效时留在原地：重新登录一次，登上了换一份新的页面重新取数；登不上，或刚登过又失效，
 * 就停下说明原因，由用户点重试。各端的子页都套这一层，页面照常调 [LocalAuthExpiry]。
 *
 * 会话层在报失效之前已经重登并重发过一次，这里再失败多半是学校那边的问题，所以不反复自动重登。
 *
 * 页面手上有内容（上次存下的也算，见 [AuthExpiryHandler.onAuthExpired] 的 `hasContent`）时在后台重登，内容一直留着，
 * 登不上只提示一句；能离线看的页面（课表）总是这样。什么都没有时才换成等待和失败的画面。
 *
 * @param onBack 非空时等待和失败的画面左上角有返回键
 * @param outlivesPage 离开页面后状态仍留着（桌面跟着账号留）：隔一阵再打开时重试一次，不直接摆上回的失败。
 *   手机上离开就清掉，重新进入组合只是从上面那页返回，不算重新打开
 */
@Composable
fun StayOnAuthExpiry(
    route: AppRoute,
    onBack: (() -> Unit)? = null,
    outlivesPage: Boolean = false,
    content: @Composable () -> Unit,
) {
    val host = LocalAuthExpiry.current
    // 放在页面自己的 ViewModel 作用域里：界面重建后还是那份新页面，离开页面时一起清
    val state: PageRelogin = viewModel(key = pageReloginKey(route)) {
        PageRelogin("${AccountContext.activeAccountId}|${AccountContext.switchEpoch}|${route.id}")
    }
    val handler = remember(state, host) {
        object : AuthExpiryHandler {
            override fun onAuthExpired(route: AppRoute, onBack: () -> Unit): Unit = onAuthExpired(route, { false }, onBack)
            override fun onAuthExpired(route: AppRoute, hasContent: () -> Boolean, onBack: () -> Unit): Unit =
                state.expired({ route.offlineCapable || hasContent() }) { host.relogin(route) }
            override suspend fun relogin(route: AppRoute): Boolean = host.relogin(route)
        }
    }
    val strings = CoreStrings.current
    val keepContent = state.keepContent
    if (outlivesPage) LaunchedEffect(state) { state.reopened() }
    // 失败之后别的请求才取到内容的，也要收回失败，不能让页面一直停在失败里
    val failedOverContent = keepContent && state.phase == PageRelogin.Phase.Failed
    LaunchedEffect(state, failedOverContent) {
        if (failedOverContent && state.dismiss()) showFailure(strings.reloginFailed)
    }
    if (keepContent || state.phase == PageRelogin.Phase.Content) {
        CompositionLocalProvider(LocalAuthExpiry provides handler) {
            key(state.round) { WithModels(state.models, content) }
        }
    } else {
        Box(Modifier.fillMaxSize().background(pageBackgroundColor).windowInsetsPadding(WindowInsets.statusBars)) {
            if (state.phase == PageRelogin.Phase.Relogin) LoadingState(strings.reloginInProgress, Modifier.fillMaxSize())
            else ErrorState(strings.reloginFailed, onRetry = state::retry, modifier = Modifier.fillMaxSize())
            if (onBack != null) Box(Modifier.padding(start = 12.dp, top = 8.dp)) { BackButton(onBack) }
        }
    }
}

internal fun pageReloginKey(route: AppRoute): String = "page-relogin-${route.id}"

/**
 * 各页上次重登结束的时刻，成败都算。记在页面之外：退出去马上再打开是一份新的页面，仍算在同一个时间窗里。
 */
internal class ReloginTimes(
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val endedAt = mutableMapOf<String, Long>()

    fun ended(key: String) {
        endedAt[key] = now()
    }

    fun justEnded(key: String): Boolean = endedAt[key]?.let { now() - it in 0 until WINDOW_MS } == true

    companion object {
        /** 重登之后这么久以内不再自动重登。与 `AutoReopenGuard` 同值。 */
        const val WINDOW_MS = 30_000L

        val shared = ReloginTimes()
    }
}

/**
 * 一页的登录失效走到哪一步了。登录由它自己跑，不归界面：页面被盖住、切走、重建时照样跑完，回来接着看结果，
 * 不会中断后从头再登、再弹一次短信验证。
 *
 * @param key 哪个账号会话的哪一页，见 [ReloginTimes]
 */
internal class PageRelogin(
    private val key: String,
    private val times: ReloginTimes = ReloginTimes.shared,
) : ViewModel() {
    enum class Phase { Content, Relogin, Failed }

    var phase by mutableStateOf(Phase.Content)
        private set

    /** 换过几份页面。 */
    var round by mutableIntStateOf(0)
        private set

    /** 这一份页面的 ViewModel 存在这里：换页时连同还在跑的请求一起清掉，不留在后台。 */
    var models = ViewModelStore()
        private set

    private var hasContent by mutableStateOf(NO_CONTENT)

    /** 页面此刻还有内容，重登期间和失败后都留着；用户中途换了筛选、内容清空了，就改成等待和报错的画面。 */
    val keepContent: Boolean get() = hasContent()

    private var relogin: suspend () -> Boolean = { false }

    /** 停下过：之后只有用户重试才再登，隔多久都不自动登，免得登录失败后一次次去碰学校。 */
    private var stopped = false

    /**
     * 页面报失效。同一次失效的几个请求先后报来只算一次；刚重登过（不论成败）或已经停下的不再自动登，
     * 课表那样几个请求各报各的，不能一个接一个地登录学校。
     */
    fun expired(hasContent: () -> Boolean, relogin: suspend () -> Boolean) {
        if (phase != Phase.Content) return
        this.hasContent = hasContent
        this.relogin = relogin
        if (stopped || times.justEnded(key)) stop() else signIn()
    }

    /** 用户离开后又打开这一页。 */
    fun reopened() {
        if (phase == Phase.Failed && !times.justEnded(key)) signIn()
    }

    fun retry() {
        if (phase == Phase.Failed) signIn()
    }

    /** 页面有内容，失败提示一句就收起；返回这次有没有收起。 */
    fun dismiss(): Boolean {
        if (phase != Phase.Failed) return false
        phase = Phase.Content
        return true
    }

    private fun signIn() {
        phase = Phase.Relogin
        viewModelScope.launch {
            val ok = try {
                relogin()
            } catch (_: CancellationException) {
                // 切账号会取消登录任务；页面自己还在，按没登上算，不能停在等待画面
                ensureActive()
                false
            }
            times.ended(key)
            if (ok) renew() else stop()
        }
    }

    private fun stop() {
        stopped = true
        phase = Phase.Failed
    }

    private fun renew() {
        models.clear()
        models = ViewModelStore()
        hasContent = NO_CONTENT
        stopped = false
        round++
        phase = Phase.Content
    }

    override fun onCleared() {
        models.clear()
    }

    private companion object {
        val NO_CONTENT: () -> Boolean = { false }
    }
}

/** 用 [models] 存 [content] 里的 ViewModel，其余（SavedStateHandle 等）沿用原来的作用域。 */
@Composable
private fun WithModels(models: ViewModelStore, content: @Composable () -> Unit) {
    val parent = checkNotNull(LocalViewModelStoreOwner.current) { "页面外面没有 ViewModelStoreOwner" } // l10n-ignore
    val owner = remember(models, parent) { ownerOf(models, parent) }
    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, content = content)
}

private fun ownerOf(models: ViewModelStore, parent: ViewModelStoreOwner): ViewModelStoreOwner =
    if (parent is HasDefaultViewModelProviderFactory) {
        object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory by parent {
            override val viewModelStore: ViewModelStore = models
        }
    } else {
        object : ViewModelStoreOwner {
            override val viewModelStore: ViewModelStore = models
        }
    }
