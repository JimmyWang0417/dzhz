package com.xjtu.toolbox.officialservices

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import com.xjtu.toolbox.ui.input.appCombinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.rememberPhoneDialer
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.AppSearchBar
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.FullPageState
import com.xjtu.toolbox.ui.components.SkeletonList
import com.xjtu.toolbox.ui.components.appTonalButtonColors
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.util.searchRanked
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val ALL = "全部"

typealias OfficialServicesIcon = @Composable (
    url: String,
    colorFilter: ColorFilter?,
    modifier: Modifier,
    onLoaded: (Boolean) -> Unit,
) -> Unit

private val LocalOfficialServicesIcon = staticCompositionLocalOf<OfficialServicesIcon?> { null }

/** 官方服务宫格、专区与详情。由本端提供浏览器、明文策略及图标加载。 */
@Composable
fun OfficialServicesDirectoryScreen(
    vm: OfficialServicesDirectoryViewModel,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    offCampus: Boolean? = null,
    toVpnUrl: (String) -> String,
    cleartextAllowed: (String) -> Boolean,
    showMessage: (String) -> Unit,
    renderIcon: OfficialServicesIcon? = null,
    warmUpKey: Any? = null,
    warmUpSso: suspend () -> Unit = {},
    onWarmUpFailure: (Exception) -> Unit = {},
    parseUrl: (String) -> OfficialServiceUrl? = ::parseOfficialServiceUrl,
    resolveOffCampus: (suspend () -> Boolean?)? = null,
    topBarActions: (@Composable () -> Unit)? = null,
    onOpenSuperApp: (() -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.OfficialServices, onBack) } }
    LaunchedEffect(vm.toast) {
        vm.toast?.let {
            showMessage(it)
            vm.toast = null
        }
    }
    // 进页先把统一认证的登录态补新；补不上（没网、取消了短信验证）也照样能点，网页里还能自己登录
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    // Tie both authentication and waiting taps to one visible account session.
    val session = vm.session
    val scope = androidx.compose.runtime.key(vm, warmUpKey, visible.value) { rememberCoroutineScope() }
    var warmUp by remember(scope) { mutableStateOf<Job?>(null) }
    LaunchedEffect(scope) {
        warmUp = warmUpKey?.takeIf { visible.value }?.let {
            scope.launch {
                try {
                    warmUpSso()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onWarmUpFailure(e)
                }
            }
        }
    }
    // 补新途中点了服务：等它跑完再开，注进浏览器的才是新的 TGC；连点只开一次
    val loaded = vm.categories
    val clickScope = androidx.compose.runtime.key(scope, session, loaded) { rememberCoroutineScope() }
    var pendingOpen by remember(clickScope) { mutableStateOf<Job?>(null) }
    val openUrl: (OfficialServiceEntry, String) -> Unit = { service, url ->
        if (visible.value && pendingOpen?.isActive != true) pendingOpen = clickScope.launch {
            warmUp?.join()
            if (visible.value && vm.canOpen(loaded, service)) onOpen(url)
        }
    }

    var query by rememberSaveable(vm, session) { mutableStateOf("") }
    var selected by rememberSaveable(vm, session) { mutableStateOf(ALL) }
    var zone by remember(clickScope) { mutableStateOf<OfficialServiceEntry?>(null) }
    var detail by remember(clickScope) { mutableStateOf<OfficialServiceEntry?>(null) }
    // Keep only the redacted preview across list replacement, never a previous live URL.
    var preview by remember(scope, session) { mutableStateOf<OfficialServiceEntry?>(null) }
    var previewAsZone by remember(scope, session) { mutableStateOf(false) }
    var openRequest by remember(scope, session) {
        mutableStateOf<OfficialServicesDirectoryViewModel.OpenRequest?>(null)
    }

    // null = 缓存也没有、接口还没回来（或失败）：下面分别出骨架屏 / 整页报错
    val categories = loaded.orEmpty()
    // 搜索要搜到专区里的子服务；同一服务挂在多个分类下只出一次
    val everything = remember(categories) {
        // 按「名称 + 地址 + 访问方式」去重：同一服务跨分类只出一次，共用地址但名称或校内标记不同的条目都留着
        categories.flatMap { c -> c.services.flatMap { listOf(it) + it.children } }
            .distinctBy { Triple(it.name, it.url.ifEmpty { it.id }, it.campusOnly) }
    }
    val results = remember(everything, query) { everything.searchRanked(query, OfficialServiceEntry::searchFields) }
    // 收藏（#959）：只存本机，按收藏先后排；清单里已经没有的服务不显示
    val favorites = remember(vm, session) { DirectoryFavorites(vm.offlineIndex) }
    val hasFavorites = favorites.keys.isNotEmpty()
    val byFavoriteKey = if (vm.offlineIndex == null) {
        remember(everything) { everything.associateBy { it.originalFavoriteKey() } }
    } else {
        // Native digests can be costly for a large directory. Never reuse links from a previous list.
        var matches by remember(favorites, everything) { mutableStateOf(emptyMap<String, OfficialServiceEntry>()) }
        LaunchedEffect(favorites, everything, hasFavorites) {
            if (hasFavorites) matches = withContext(Dispatchers.Default) {
                everything.mapNotNull { entry -> favorites.key(entry)?.let { it to entry } }.toMap()
            }
        }
        matches
    }
    val favoriteServices = remember(byFavoriteKey, favorites.keys) { favorites.keys.mapNotNull { byFavoriteKey[it] } }
    // 分类胶囊：选中某一类只画这一类；在线清单替换后原选择不在了就回到「全部」
    val shown = if (selected == ALL) categories else categories.filter { it.name == selected }.ifEmpty { categories }
    LaunchedEffect(categories.map { it.name }) {
        if (loaded != null && selected != ALL && categories.none { it.name == selected }) selected = ALL
    }
    // 只能校内访问的服务：App 判定在校外（全局走 WebVPN）时换成网关地址。
    fun openTarget(s: OfficialServiceEntry, viaVpn: Boolean) {
        if (s.needsRefresh) {
            if (visible.value && preview === s) {
                openRequest = vm.refreshForOpen(loaded, s)
                if (openRequest != null) showMessage("正在刷新服务目录")
            }
            return
        }
        if (!vm.canOpen(loaded, s)) return
        val url = try {
            if (viaVpn) toVpnUrl(s.url) else s.url
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            showMessage("WebVPN 网址转换失败")
            return
        }
        openUrl(s, url)
    }
    val openIssue = { s: OfficialServiceEntry ->
        s.openIssue(cleartextAllowed, parseUrl)
    }
    // 内置浏览器打不开的入口（微信小程序、校外明文地址）先进详情，让用户看到原因再决定
    val openDirect: (OfficialServiceEntry) -> Unit = { s ->
        if (visible.value && vm.canUse(loaded, s)) {
            when {
                !s.isZone -> openTarget(s, s.campusOnly && offCampus == true)
                s.isOfflineEntry && vm.offlineIndex != null -> {
                    previewAsZone = true
                    preview = s
                }
                else -> zone = s
            }
        }
    }
    var checking by remember(clickScope) { mutableStateOf<Job?>(null) }
    val showDetail: (OfficialServiceEntry) -> Unit = { s ->
        checking?.cancel()
        openRequest = null
        zone = null
        previewAsZone = false
        preview = null
        if (visible.value && vm.canUse(loaded, s)) {
            if (s.isOfflineEntry && vm.offlineIndex != null) preview = s else detail = s
        }
    }
    val open: (OfficialServiceEntry) -> Unit = { s ->
        when {
            !visible.value || checking?.isActive == true || pendingOpen?.isActive == true -> Unit
            openIssue(s) != null -> showDetail(s)
            s.isZone || !s.campusOnly || offCampus != null || resolveOffCampus == null -> openDirect(s)
            else -> checking = clickScope.launch {
                // Only automatic entry consults the network. The two detail actions are explicit choices.
                val viaVpn = resolveOffCampus()
                if (!visible.value || !vm.canOpen(loaded, s)) return@launch
                if (viaVpn == null) {
                    zone = null
                    detail = s
                } else openTarget(s, viaVpn)
            }
        }
    }

    LaunchedEffect(clickScope, preview, previewAsZone) {
        val selectedPreview = preview ?: return@LaunchedEffect
        val index = vm.offlineIndex ?: return@LaunchedEffect
        if (loaded == null || loaded.any { group -> group.services.any { it === selectedPreview ||
                it.children.any { child -> child === selectedPreview } } }) return@LaunchedEffect
        val fresh = withContext(Dispatchers.Default) {
            try {
                index.resolveDetail(selectedPreview, loaded)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
        if (!visible.value || preview !== selectedPreview || loaded !== vm.categories) return@LaunchedEffect
        val requested = vm.matchesRefresh(openRequest, selectedPreview)
        openRequest = null
        preview = null
        when {
            fresh == null || !vm.canUse(loaded, fresh) -> showMessage("服务信息已变化，请从新目录重新选择")
            previewAsZone -> zone = fresh
            requested -> open(fresh)
            else -> detail = fresh
        }
    }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 顶栏走统一入口 PageScaffold（#833 之后全仓唯一画顶栏的地方）：这一页原来自己拼 Scaffold + GlassTopAppBar，
    // 采样、上报滚动位置这些后来在骨架里修的都没吃到，下滑时顶栏的模糊就丢了
    CompositionLocalProvider(LocalOfficialServicesIcon provides renderIcon) {
        PageScaffold(
            title = "官方服务",
            onBack = onBack,
            scrollBehavior = scrollBehavior,
            actions = if (topBarActions == null && onOpenSuperApp == null) null else {
                {
                    topBarActions?.invoke()
                    onOpenSuperApp?.let { openSuperApp ->
                        com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onClick = openSuperApp) {
                            top.yukonga.miuix.kmp.basic.Icon(
                                imageVector = superAppGearIcon,
                                contentDescription = "在浏览器打开移动交大",
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            },
        ) { page ->
            val glassTop = page.top
            // 两个 Overlay 都放在这一层 Box 里
            Box(Modifier.fillMaxSize()) {
                AppPullToRefresh(
                    isRefreshing = vm.refreshing,
                    onRefresh = vm::refresh,
                    scrollBehavior = scrollBehavior,
                    topPadding = glassTop,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    when {
                        loaded == null && vm.error != null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = glassTop)) {
                            ErrorState(vm.error.orEmpty(), onRetry = vm::refresh, modifier = Modifier.fillMaxSize())
                        }
                        loaded == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = glassTop)) {
                            SkeletonList(Modifier.fillMaxSize(), rows = 5, rowHeight = 120.dp)
                        }
                        else -> LazyColumn(
                            Modifier.fillMaxSize().overScrollVertical(),
                            // 实际滚动位置报给顶栏（下拉刷新那层提供的接收方），顶栏的雾和折叠都按它走
                            state = com.xjtu.toolbox.ui.glass.rememberReportedLazyListState(),
                            contentPadding = PaddingValues(top = glassTop + 8.dp, bottom = 24.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            officialServiceItems(
                                allCategories = categories,
                                categories = shown,
                                results = results,
                                query = query,
                                selected = selected,
                                serviceCount = everything.count { !it.isZone },
                                favorites = favoriteServices,
                                onQueryChange = { query = it },
                                onSelect = { selected = it },
                                onOpen = open,
                                onDetail = showDetail,
                            )
                        }
                    }
                }

                // miuix 的 Overlay 只有 Scaffold 提供宿主，必须放在内容里
                val shownZone = zone ?: preview?.takeIf { previewAsZone && loaded != null }
                val shownDetail = detail ?: preview?.takeIf { !previewAsZone && loaded != null }
                ZoneServicesSheet(shownZone, onDismiss = {
                    zone = null
                    if (previewAsZone) preview = null
                }, onOpen = open, onDetail = showDetail)
                ServiceInfoSheet(
                    shownDetail,
                    issue = shownDetail?.let(openIssue),
                    favored = shownDetail?.let { favorites.has(it) } == true,
                    onToggleFavorite = {
                        if (visible.value && !vm.updateFavorite(loaded, it, favorites::toggle))
                            showMessage("暂时无法保存收藏，请稍后重试")
                    },
                    autoVpn = detail?.let { it.campusOnly && offCampus == true } == true,
                    onDismiss = { detail = null; preview = null; openRequest = null },
                    // 详情里的「打开」是用户看过提示后的决定：直接开，不再绕回详情
                    onOpen = openDirect,
                    onOpenAlt = { s -> openTarget(s, !(s.campusOnly && offCampus == true)) },
                )
            }
        }
    }
}

/** 宫格页的列表内容：搜索、分类胶囊、分类卡片与页尾说明。 */
private fun LazyListScope.officialServiceItems(
    /** 全部分类：生成筛选胶囊（选中一类后其他胶囊也得在）。 */
    allCategories: List<OfficialServiceGroup>,
    /** 当前要画的分类（「全部」或选中的那一类）。 */
    categories: List<OfficialServiceGroup>,
    results: List<OfficialServiceEntry>,
    query: String,
    selected: String,
    serviceCount: Int,
    /** 收藏的服务（#959），排在分类前面；空就不画。 */
    favorites: List<OfficialServiceEntry>,
    onQueryChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onOpen: (OfficialServiceEntry) -> Unit,
    onDetail: (OfficialServiceEntry) -> Unit,
) {
    item(key = "search") {
        AppSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            label = "搜索 $serviceCount 项服务",
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }
    if (query.isNotBlank()) {
        item(key = "results") {
            if (results.isEmpty()) {
                EmptyState(title = "没有找到相关服务", subtitle = "试试服务名、拼音或主管部门", modifier = Modifier.fillMaxWidth().padding(top = 48.dp))
            } else {
                SectionCard(title = "搜索结果", count = results.size) { ServiceGrid(results, onOpen, onDetail) }
            }
        }
    } else {
        if (favorites.isNotEmpty() && selected == ALL) {
            item(key = "favorites") {
                SectionCard(title = "我的收藏", count = favorites.size) { ServiceGrid(favorites, onOpen, onDetail) }
            }
        }
        item(key = "chips") {
            AppChipTabRow(
                options = listOf(ALL) + allCategories.map { it.name },
                selected = selected,
                onSelect = onSelect,
                label = { it },
            )
        }
        itemsIndexed(categories, key = { i, c -> "$i-${c.name}" }) { i, c ->
            SectionCard(title = c.name, count = c.services.size, modifier = Modifier.enterOnce(i)) {
                ServiceGrid(c.services, onOpen, onDetail)
            }
        }
    }
    item(key = "note-login") {
        Text(
            "服务在内置浏览器里打开，统一认证的登录态有效时免密进入；进入本页时会先确认登录态，必要时重新登录。校内服务在校外自动走 WebVPN。",
            style = MiuixTheme.textStyles.footnote2,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
    }
}

/** 专区子服务弹层：条目多时（如 40 个四列排十行）会超出高度，必须能滚到底。 */
@Composable
private fun ZoneServicesSheet(zone: OfficialServiceEntry?, onDismiss: () -> Unit, onOpen: (OfficialServiceEntry) -> Unit, onDetail: (OfficialServiceEntry) -> Unit) {
    OverlayBottomSheet(show = zone != null, title = zone?.name.orEmpty(), onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
            zone?.let { ServiceGrid(it.children, { s -> onDismiss(); onOpen(s) }, onDetail) }
        }
    }
}

/** 服务详情弹层。 */
@Composable
private fun ServiceInfoSheet(
    detail: OfficialServiceEntry?,
    issue: String?,
    favored: Boolean,
    onToggleFavorite: (OfficialServiceEntry) -> Unit,
    autoVpn: Boolean,
    onDismiss: () -> Unit,
    onOpen: (OfficialServiceEntry) -> Unit,
    onOpenAlt: (OfficialServiceEntry) -> Unit,
) {
    OverlayBottomSheet(show = detail != null, title = detail?.name.orEmpty(), onDismissRequest = onDismiss) {
        detail?.let {
            ServiceDetail(
                it,
                issue = issue,
                favored = favored,
                onToggleFavorite = { onToggleFavorite(it) },
                autoVpn = autoVpn,
                onOpen = { if (!it.needsRefresh) onDismiss(); onOpen(it) },
                onOpenAlt = { onDismiss(); onOpenAlt(it) },
            )
        }
    }
}


/** 一个分类：标题、数量和服务宫格，装在一张圆角卡片里。 */
@Composable
private fun SectionCard(title: String, count: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(AppCardColor)
            .padding(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
    ) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Text("$count", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

/** 等宽宫格：手机 4 列，宽屏按约 84dp 一格加列；最后一行不足的留空，不拉伸。 */
@Composable
private fun ServiceGrid(services: List<OfficialServiceEntry>, onClick: (OfficialServiceEntry) -> Unit, onLongClick: (OfficialServiceEntry) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 84.dp).toInt().coerceIn(4, 8)
        Column {
            services.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { s -> ServiceTile(s, Modifier.weight(1f), { onClick(s) }, { onLongClick(s) }) }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServiceTile(s: OfficialServiceEntry, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .appCombinedClickable(onClickLabel = if (s.needsRefresh) "服务详情" else "打开",
                onLongClickLabel = "服务详情", onLongClick = onLongClick, onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            ServiceIcon(s, 46.dp)
            // 专区：右上角标出里面有几项
            if (s.isZone) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-5).dp).size(18.dp).clip(CircleShape).background(MiuixTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text("${s.children.size}", fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = MiuixTheme.colorScheme.onPrimary)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            s.name,
            style = MiuixTheme.textStyles.footnote1,
            textAlign = TextAlign.Center,
            maxLines = 2,
            minLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 学校的图标是透明底的线稿，有的带彩色或白色的块：浅色模式垫浅色底板原样画；深色模式换深色底板，
 * 图标做「反色再转 180° 色相」（[ICON_DARK_FILTER]，#954）——明暗颠倒、色相不变：黑线变白，白块变深，
 * 蓝的还是蓝的。不能整体染成一种浅色：带色的图标会糊成一片单色。图没到或取不到时显示服务名的首字。
 */
@Composable
private fun ServiceIcon(s: OfficialServiceEntry, size: Dp) {
    var loaded by remember(s.icon) { mutableStateOf(false) }
    val dark = com.xjtu.toolbox.ui.theme.LocalIsDarkTheme.current
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(if (dark) ICON_PLATE_DARK else ICON_PLATE),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) Text(s.name.take(1), fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.SemiBold,
            color = if (dark) ICON_FALLBACK_DARK else ICON_FALLBACK)
        val renderIcon = LocalOfficialServicesIcon.current
        val url = s.icon
        if (url != null && renderIcon != null) {
            renderIcon(url, if (dark) ICON_DARK_FILTER else null, Modifier.size(size * 0.68f)) { loaded = it }
        }
    }
}

/** Keep the original order when upgrading older on-device favorites. */
/** 安卓那边同一个包里已有 `ServiceFavorites`，重名会打不出正式包。 */
private class DirectoryFavorites(private val index: OfficialServiceIndex?) {
    private val store = com.xjtu.toolbox.platform.keyValueStore("official_service_favorites", retainCorruptCopy = index == null)
    var keys by mutableStateOf(emptyList<String>())
        private set

    init {
        val existing = store.getString(KEY).orEmpty().split('\n').filter { it.isNotBlank() }
        keys = runCatching { normalized(existing) }.getOrDefault(existing)
        if (keys != existing) runCatching { persist(keys) }
    }

    private fun normalized(values: List<String>): List<String> {
        val resolver = index ?: return values
        return values.map(resolver::migrateKey).distinct()
    }

    fun key(s: OfficialServiceEntry): String? {
        val resolver = index ?: return s.originalFavoriteKey()
        return runCatching { resolver.key(s) }.getOrNull()
    }

    fun has(s: OfficialServiceEntry) = key(s) in keys

    fun toggle(s: OfficialServiceEntry): Boolean {
        val k = key(s) ?: return false
        val updated = if (k in keys) keys - k else keys + k
        return runCatching {
            val safe = normalized(updated)
            persist(safe)
            keys = safe
        }.isSuccess
    }

    private fun persist(values: List<String>) {
        store.putStringDurably(KEY, values.joinToString("\n").ifEmpty { null })
    }

    private companion object { const val KEY = "keys" }
}

private val ICON_PLATE = Color(0xFFEFF3F9)
private val ICON_FALLBACK = Color(0xFF2F6BD8)
private val ICON_PLATE_DARK = Color(0xFF262A31)

/**
 * 深色模式的图标滤镜：`invert(1) hue-rotate(180deg)`（CSS 滤镜规范里的矩阵）合成一个颜色矩阵。
 * 转 180° 的色相矩阵 H 每行和为 1，所以 H·(255 − c) = 255 − H·c：矩阵取 −H、偏移 255；透明度不动。
 */
private val ICON_DARK_FILTER = androidx.compose.ui.graphics.ColorFilter.colorMatrix(
    androidx.compose.ui.graphics.ColorMatrix(
        floatArrayOf(
            0.574f, -1.430f, -0.144f, 0f, 255f,
            -0.426f, -0.430f, -0.144f, 0f, 255f,
            -0.426f, -1.430f, 0.856f, 0f, 255f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
private val ICON_FALLBACK_DARK = Color(0xFF8DB4FF)

/** 使用次数：一万以下照写，一万起写「x.x万」、百万起写整万、一亿起写「x.x亿」（#955）。 */
fun formatOfficialServiceUses(n: Int): String {
    fun oneDecimal(v: Double): String {
        val r = kotlin.math.round(v * 10) / 10
        return if (r % 1.0 == 0.0) r.toLong().toString() else r.toString()
    }
    return when {
        n < 10_000 -> n.toString()
        n < 1_000_000 -> oneDecimal(n / 10_000.0) + "万"
        n < 100_000_000 -> (n / 10_000).toString() + "万"
        else -> oneDecimal(n / 100_000_000.0) + "亿"
    }
}

@Composable
private fun ServiceDetail(
    s: OfficialServiceEntry,
    issue: String?,
    favored: Boolean,
    onToggleFavorite: () -> Unit,
    autoVpn: Boolean,
    onOpen: () -> Unit,
    onOpenAlt: () -> Unit,
) {
    val dial = rememberPhoneDialer()
    Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceIcon(s, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (s.department.isNotBlank()) Text(s.department, style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                    val meta = listOfNotNull(
                        "校内服务".takeIf { s.campusOnly },
                        "${s.children.size} 项服务".takeIf { s.isZone },
                        "${formatOfficialServiceUses(s.clicks)} 次使用".takeIf { s.clicks > 0 },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
                top.yukonga.miuix.kmp.basic.IconButton(onClick = onToggleFavorite) {
                    top.yukonga.miuix.kmp.basic.Icon(
                        if (favored) androidx.compose.material.icons.Icons.Filled.Star else androidx.compose.material.icons.Icons.Filled.StarBorder,
                        contentDescription = if (favored) "取消收藏" else "收藏",
                        tint = if (favored) Color(0xFFF5B400) else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    )
                }
            }
            issue?.let { issue ->
                Spacer(Modifier.height(14.dp))
                Text(issue, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
            }
            if (s.description.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(s.description, style = MiuixTheme.textStyles.body2)
            }
            if (s.contact.isNotBlank()) {
                val shown = s.contact.displayDirectoryContact()
                // 取不出号码时就不把号码画成可点的蓝色（toDialableTel 的约定）。
                val first = firstDialableTel(s.contact)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("联系电话", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.width(64.dp))
                    Text(
                        shown,
                        style = MiuixTheme.textStyles.footnote1,
                        color = if (first != null) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                        modifier = if (first != null) Modifier.clip(RoundedCornerShape(6.dp)).clickable(onClickLabel = "拨打") { dial(first) } else Modifier,
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Button(onClick = onOpen, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColorsPrimary()) {
            Text(
                when {
                    s.needsRefresh -> "刷新并打开"
                    s.isZone -> "查看专区"
                    autoVpn -> "经 WebVPN 打开"
                    else -> "打开"
                },
                color = MiuixTheme.colorScheme.onPrimary,
            )
        }
        if (!s.isZone && !s.needsRefresh) {
            Spacer(Modifier.height(10.dp))
            // 和上面相反的那条路：校园网判错了也有退路
            Button(onClick = onOpenAlt, modifier = Modifier.fillMaxWidth(), colors = appTonalButtonColors()) {
                Text(if (autoVpn) "直接打开（已连校园网）" else "通过 WebVPN 打开（校外）")
            }
        }
    }
}

private val superAppGearIcon: androidx.compose.ui.graphics.vector.ImageVector by lazy {
    androidx.compose.ui.graphics.vector.ImageVector.Builder(
        name = "SuperAppGear",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        addPath(
            pathData = androidx.compose.ui.graphics.vector.PathParser().parsePathString(
                "M21.74 10.89 L22.05 10.95 L22.35 11.02 L22.66 11.1 L22.97 11.18 L22.99 11.59 L23 12 L22.99 12.41 L22.97 12.82 L22.66 12.9 L22.35 12.98 L22.05 13.05 L21.74 13.11 L21.7 13.41 L21.65 13.7 L21.59 14 L21.53 14.29 L21.53 14.29 L21.8 14.45 L22.06 14.62 L22.33 14.8 L22.59 14.98 L22.47 15.37 L22.34 15.76 L22.19 16.15 L22.03 16.53 L21.71 16.5 L21.39 16.46 L21.08 16.42 L20.77 16.37 L20.63 16.64 L20.49 16.9 L20.33 17.16 L20.17 17.41 L20.17 17.41 L20.37 17.66 L20.56 17.91 L20.75 18.16 L20.93 18.42 L20.69 18.75 L20.43 19.07 L20.16 19.38 L19.87 19.68 L19.59 19.55 L19.3 19.41 L19.02 19.26 L18.75 19.11 L18.53 19.31 L18.3 19.51 L18.07 19.7 L17.83 19.88 L17.83 19.88 L17.93 20.18 L18.02 20.48 L18.11 20.78 L18.2 21.09 L17.85 21.31 L17.5 21.53 L17.14 21.73 L16.77 21.91 L16.55 21.69 L16.33 21.46 L16.12 21.22 L15.91 20.99 L15.63 21.1 L15.35 21.21 L15.07 21.31 L14.78 21.4 L14.78 21.4 L14.78 21.71 L14.76 22.03 L14.74 22.34 L14.72 22.66 L14.32 22.75 L13.91 22.83 L13.5 22.9 L13.09 22.95 L12.96 22.66 L12.83 22.37 L12.71 22.07 L12.6 21.78 L12.3 21.8 L12 21.8 L11.7 21.8 L11.4 21.78 L11.4 21.78 L11.29 22.07 L11.17 22.37 L11.04 22.66 L10.91 22.95 L10.5 22.9 L10.09 22.83 L9.68 22.75 L9.28 22.66 L9.26 22.34 L9.24 22.03 L9.22 21.71 L9.22 21.4 L8.93 21.31 L8.65 21.21 L8.37 21.1 L8.09 20.99 L8.09 20.99 L7.88 21.22 L7.67 21.46 L7.45 21.69 L7.23 21.91 L6.86 21.73 L6.5 21.53 L6.15 21.31 L5.8 21.09 L5.89 20.78 L5.98 20.48 L6.07 20.18 L6.17 19.88 L5.93 19.7 L5.7 19.51 L5.47 19.31 L5.25 19.11 L5.25 19.11 L4.98 19.26 L4.7 19.41 L4.41 19.55 L4.13 19.68 L3.84 19.38 L3.57 19.07 L3.31 18.75 L3.07 18.42 L3.25 18.16 L3.44 17.91 L3.63 17.66 L3.83 17.41 L3.67 17.16 L3.51 16.9 L3.37 16.64 L3.23 16.37 L3.23 16.37 L2.92 16.42 L2.61 16.46 L2.29 16.5 L1.97 16.53 L1.81 16.15 L1.66 15.76 L1.53 15.37 L1.41 14.98 L1.67 14.8 L1.94 14.62 L2.2 14.45 L2.47 14.29 L2.41 14 L2.35 13.7 L2.3 13.41 L2.26 13.11 L2.26 13.11 L1.95 13.05 L1.65 12.98 L1.34 12.9 L1.03 12.82 L1.01 12.41 L1 12 L1.01 11.59 L1.03 11.18 L1.34 11.1 L1.65 11.02 L1.95 10.95 L2.26 10.89 L2.3 10.59 L2.35 10.3 L2.41 10 L2.47 9.71 L2.47 9.71 L2.2 9.55 L1.94 9.38 L1.67 9.2 L1.41 9.02 L1.53 8.63 L1.66 8.24 L1.81 7.85 L1.97 7.47 L2.29 7.5 L2.61 7.54 L2.92 7.58 L3.23 7.63 L3.37 7.36 L3.51 7.1 L3.67 6.84 L3.83 6.59 L3.83 6.59 L3.63 6.34 L3.44 6.09 L3.25 5.84 L3.07 5.58 L3.31 5.25 L3.57 4.93 L3.84 4.62 L4.13 4.32 L4.41 4.45 L4.7 4.59 L4.98 4.74 L5.25 4.89 L5.47 4.69 L5.7 4.49 L5.93 4.3 L6.17 4.12 L6.17 4.12 L6.07 3.82 L5.98 3.52 L5.89 3.22 L5.8 2.91 L6.15 2.69 L6.5 2.47 L6.86 2.27 L7.23 2.09 L7.45 2.31 L7.67 2.54 L7.88 2.78 L8.09 3.01 L8.37 2.9 L8.65 2.79 L8.93 2.69 L9.22 2.6 L9.22 2.6 L9.22 2.29 L9.24 1.97 L9.26 1.66 L9.28 1.34 L9.68 1.25 L10.09 1.17 L10.5 1.1 L10.91 1.05 L11.04 1.34 L11.17 1.63 L11.29 1.93 L11.4 2.22 L11.7 2.2 L12 2.2 L12.3 2.2 L12.6 2.22 L12.6 2.22 L12.71 1.93 L12.83 1.63 L12.96 1.34 L13.09 1.05 L13.5 1.1 L13.91 1.17 L14.32 1.25 L14.72 1.34 L14.74 1.66 L14.76 1.97 L14.78 2.29 L14.78 2.6 L15.07 2.69 L15.35 2.79 L15.63 2.9 L15.91 3.01 L15.91 3.01 L16.12 2.78 L16.33 2.54 L16.55 2.31 L16.77 2.09 L17.14 2.27 L17.5 2.47 L17.85 2.69 L18.2 2.91 L18.11 3.22 L18.02 3.52 L17.93 3.82 L17.83 4.12 L18.07 4.3 L18.3 4.49 L18.53 4.69 L18.75 4.89 L18.75 4.89 L19.02 4.74 L19.3 4.59 L19.59 4.45 L19.87 4.32 L20.16 4.62 L20.43 4.93 L20.69 5.25 L20.93 5.58 L20.75 5.84 L20.56 6.09 L20.37 6.34 L20.17 6.59 L20.33 6.84 L20.49 7.1 L20.63 7.36 L20.77 7.63 L20.77 7.63 L21.08 7.58 L21.39 7.54 L21.71 7.5 L22.03 7.47 L22.19 7.85 L22.34 8.24 L22.47 8.63 L22.59 9.02 L22.33 9.2 L22.06 9.38 L21.8 9.55 L21.53 9.71 L21.59 10 L21.65 10.3 L21.7 10.59 L21.74 10.89 Z M19.6 12 L19.45 13.48 L19.02 14.91 L18.32 16.22 L17.37 17.37 L16.22 18.32 L14.91 19.02 L13.48 19.45 L12 19.6 L10.52 19.45 L9.09 19.02 L7.78 18.32 L6.63 17.37 L5.68 16.22 L4.98 14.91 L4.55 13.48 L4.4 12 L4.55 10.52 L4.98 9.09 L5.68 7.78 L6.63 6.63 L7.78 5.68 L9.09 4.98 L10.52 4.55 L12 4.4 L13.48 4.55 L14.91 4.98 L16.22 5.68 L17.37 6.63 L18.32 7.78 L19.02 9.09 L19.45 10.52 Z",
            ).toNodes(),
            pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd,
            fill = androidx.compose.ui.graphics.SolidColor(Color.White),
        )
    }.build()
}

