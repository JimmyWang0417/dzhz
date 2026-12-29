package com.xjtu.toolbox.main

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.ServiceSearchContent
import com.xjtu.toolbox.inbox.InboxBell
import com.xjtu.toolbox.inbox.InboxUnreadBadge
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.nav.rememberZoomOrigin
import io.github.dzhz.ui.glass.LocalGlassHostTransform
import io.github.dzhz.ui.glass.ProvideGlassHostTransform
import io.github.dzhz.ui.glass.live.GlassToolbarStyle
import io.github.dzhz.ui.glass.live.GlassTopAppBarButtonDefaults
import io.github.dzhz.ui.glass.live.GlassTopAppBarSearchState
import io.github.dzhz.ui.glass.live.LocalGlassContentColor
import io.github.dzhz.ui.glass.live.TopAppBarSearch
import io.github.dzhz.ui.glass.live.TopAppBarSearchButton
import io.github.dzhz.ui.glass.live.rememberGlassTopAppBarSearchState
import io.github.dzhz.ui.overlay.anchorCompanion
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import com.xjtu.toolbox.ui.glass.MobileSearchInput
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme


/** 首页搜索：顶栏是 COUI 搜索组件这一层，下面是搜索结果内容层，两者分开。 */
internal class HomeSearch(
    expandedState: MutableState<Boolean>,
    queryState: MutableState<String>,
    cancelledState: MutableState<Boolean>,
    val state: GlassTopAppBarSearchState,
    val style: GlassToolbarStyle,
    val keyboard: SoftwareKeyboardController?,
) {
    var expanded by expandedState
    var query by queryState

    private var cancelled by cancelledState

    /** 上次是主动取消的就从空白开始；点结果切去底栏那一格再回来，输入还在。 */
    fun open() {
        if (cancelled) query = ""
        cancelled = false
        expanded = true
    }

    /** 点「取消」或按返回：放弃这次搜索。输入留到下次打开再清，结果层淡出那一下还看得见，这时清会闪一下默认页。 */
    fun cancel() {
        cancelled = true
        expanded = false
    }
}

@Composable
internal fun rememberHomeSearch(): HomeSearch {
    val expandedState = rememberSaveable { mutableStateOf(false) }
    val queryState = rememberSaveable { mutableStateOf("") }
    val cancelledState = rememberSaveable { mutableStateOf(false) }
    return HomeSearch(
        expandedState,
        queryState,
        cancelledState,
        rememberGlassTopAppBarSearchState(expandedState.value),
        GlassTopAppBarButtonDefaults.style(dark = LocalIsDarkTheme.current, search = true),
        LocalSoftwareKeyboardController.current,
    )
}

/** 首页搜索要各端给的几样。 */
class MobileSearchHost(
    val accountType: AccountType,
    /** 功能目录之外的入口（插件的公开页）。 */
    val extraServices: @Composable () -> List<AppService> = { emptyList() },
    /** 把输入的网址用 WebVPN 打开；null = 这一端没有 WebVPN，不显示这一项。 */
    val openWithWebVpn: ((String) -> Unit)? = null,
)

@Composable
internal fun HomeSearchResults(top: Dp, search: HomeSearch, router: AppRouter, host: MobileSearchHost) {
    ServiceSearchContent(
        topPadding = top,
        query = search.query,
        onQueryChange = { search.query = it },
        accountType = host.accountType,
        extraServices = host.extraServices(),
        // 跳进子页面时搜索页原样留着：先关搜索的话，底栏和小岱球会在新页面盖上来之前闪出来；
        // 返回时也正好回到搜索结果
        onRoute = { route ->
            search.keyboard?.hide()
            router.open(route)
        },
        onAskAgent = { prompt ->
            search.expanded = false
            if (router.canOpen(AppRoute.Agent)) {
                AgentPendingPrompt.set(prompt)
                router.selectTab(BottomTab.PIDAI)
            }
        },
        onOpenUrl = { url ->
            search.keyboard?.hide()
            router.open(AppRoute.Browser(url))
        },
        onOpenWithWebVpn = host.openWithWebVpn?.let { open ->
            { url ->
                search.keyboard?.hide()
                open(url)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun MainHomeSearchBar(
    state: GlassTopAppBarSearchState,
    style: GlassToolbarStyle,
    query: String,
    setQuery: (String) -> Unit,
    expanded: Boolean,
    onSearch: () -> Unit,
    onClose: () -> Unit,
) {
    TopAppBarSearch(
        modifier = Modifier.fillMaxWidth(),
        state = state,
        style = style,
        query = query,
        onQueryChange = setQuery,
        onSearch = onSearch,
        placeholder = CoreStrings.current.searchFeaturesPlaceholder,
        focusPending = expanded,
        onFocused = {},
        action = {
            Text(
                CommonStrings.current.cancel,
                color = LocalGlassContentColor.current,
                fontSize = TextSizes.Small,
                fontWeight = FontWeight.Medium,
            )
        },
        onActionClick = onClose,
    ) { }
}


class MobileHomeSearch internal constructor(
    expandedState: androidx.compose.runtime.MutableState<Boolean>,
    queryState: androidx.compose.runtime.MutableState<String>,
    val keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
) {
    var expanded by expandedState
    var query by queryState
}

@Composable
fun rememberMobileHomeSearch(): MobileHomeSearch {
    val expandedState = rememberSaveable { mutableStateOf(false) }
    val queryState = rememberSaveable { mutableStateOf("") }
    return MobileHomeSearch(
        expandedState,
        queryState,
        LocalSoftwareKeyboardController.current,
    )
}


/** Hosts without the platform COUI shader use the same input, focus and IME handling. */
@Composable
fun MobileSearchField(search: MobileHomeSearch) {
    if (!search.expanded) return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(
            Modifier.weight(1f).height(40.dp).background(MiuixTheme.colorScheme.surfaceContainer, CircleShape),
        ) {
            MobileSearchInput(
                query = search.query, onQueryChange = { search.query = it }, onSearch = { search.keyboard?.hide() },
                placeholder = CoreStrings.current.searchFeaturesPlaceholder, fullWidth = constraints.maxWidth.toFloat(),
            )
        }
        TextLink(
            text = CoreStrings.current.cancel,
            onClick = {
                search.query = ""
                search.expanded = false
                search.keyboard?.hide()
            },
            contentPadding = TextLinkDefaults.TouchPadding,
        )
    }
}

@Composable
fun MobileSearchButton(search: MobileHomeSearch) {
    GlassToolbarActionButton({ search.expanded = true }) {
        Icon(Icons.Default.Search, CoreStrings.current.search, modifier = Modifier.size(24.dp))
    }
}
