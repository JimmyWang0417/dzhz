package com.xjtu.toolbox.officialservices

import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.AppTile
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.onClick
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.lists.FieldRow
import androidx.compose.material.icons.filled.Phone
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import io.github.dzhz.ui.controls.PillButton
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.platform.rememberPhoneDialer
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import com.xjtu.toolbox.util.searchRanked
import io.github.dzhz.ui.overlay.RoundSheet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val ALL = "全部" // l10n-ignore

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
    /** 进页就要找的服务，见 [AppRoute.OfficialServices.find]。 */
    find: String = "",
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
    /** 顶栏右侧的按钮。用 `open` 打开目录之外的地址，它同样先等统一认证补新。 */
    topBarActions: (@Composable (open: (String) -> Unit) -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val strings = CampusStrings.current
    val common = CommonStrings.current
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.OfficialServices(find), onBack) } }
    LaunchedEffect(vm.toast) {
        vm.toast?.let {
            showMessage(it)
            vm.toast = null
        }
    }
    // 进页先把统一认证的登录态补新；补不上（没网、取消了短信验证）也照样能点，网页里还能自己登录
    val visible = io.github.dzhz.ui.page.LocalPageVisible.current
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
    // 等的时候目录可能刚好刷新完：入口还在就照样打开，不能让这一下点击没了
    val openScope = androidx.compose.runtime.key(scope, session) { rememberCoroutineScope() }
    var pendingOpen by remember(openScope) { mutableStateOf<Job?>(null) }
    fun openAfterWarmUp(url: String, stillValid: () -> Boolean) {
        if (visible.value && pendingOpen?.isActive != true) pendingOpen = openScope.launch {
            warmUp?.join()
            if (visible.value && stillValid()) onOpen(url)
        }
    }
    val openUrl: (OfficialServiceEntry, String) -> Unit = { service, url ->
        openAfterWarmUp(url) { vm.current(service)?.let { vm.canOpen(vm.categories, it) } == true }
    }

    var query by rememberSaveable(vm, session) { mutableStateOf(find) }
    var selected by rememberSaveable(vm, session) { mutableStateOf(ALL) }
    // 目录刷新后，开着的专区和详情换成新目录里的同一项；新目录里没有了就关掉
    var zonePick by remember(scope, session) { mutableStateOf<OfficialServiceEntry?>(null) }
    var detailPick by remember(scope, session) { mutableStateOf<OfficialServiceEntry?>(null) }
    val zone = remember(zonePick, loaded) { zonePick?.let(vm::current) }
    val detail = remember(detailPick, loaded) { detailPick?.let(vm::current) }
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
                if (openRequest != null) showMessage(strings.officialRefreshingDirectory)
            }
            return
        }
        // 等校内外判断的时候目录可能刚刷新完，按此刻的目录核对
        if (!vm.canOpen(vm.categories, s)) return
        val url = try {
            if (viaVpn) toVpnUrl(s.url) else s.url
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            showMessage(strings.officialVpnConvertFailed)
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
                else -> zonePick = s
            }
        }
    }
    var checking by remember(openScope) { mutableStateOf<Job?>(null) }
    val showDetail: (OfficialServiceEntry) -> Unit = { s ->
        checking?.cancel()
        openRequest = null
        zonePick = null
        previewAsZone = false
        preview = null
        if (visible.value && vm.canUse(loaded, s)) {
            if (s.isOfflineEntry && vm.offlineIndex != null) preview = s else detailPick = s
        }
    }
    val open: (OfficialServiceEntry) -> Unit = { s ->
        when {
            !visible.value || checking?.isActive == true || pendingOpen?.isActive == true -> Unit
            openIssue(s) != null -> showDetail(s)
            s.isZone || !s.campusOnly || offCampus != null || resolveOffCampus == null -> openDirect(s)
            else -> checking = openScope.launch {
                // Only automatic entry consults the network. The two detail actions are explicit choices.
                val viaVpn = resolveOffCampus()
                // 判断期间目录刷新过：换成新目录里的同一项，不能让这一下点击没了
                val now = vm.current(s)
                if (!visible.value || now == null || !vm.canOpen(vm.categories, now)) return@launch
                if (viaVpn == null) {
                    zonePick = null
                    detailPick = now
                } else openTarget(now, viaVpn)
            }
        }
    }

    // 从首页搜索点进来的直接打开那一项，只开一次；重名的、目录里没有的留在搜索结果里自己挑
    var finding by rememberSaveable(find) { mutableStateOf(find.isNotBlank()) }
    var opening by remember(openScope) { mutableStateOf(false) }
    val settling = io.github.dzhz.ui.page.LocalPageSettling.current.value
    LaunchedEffect(finding, loaded, visible.value, settling) {
        if (!finding || loaded == null || !visible.value || settling) return@LaunchedEffect
        finding = false
        everything.filter { it.name == find }.singleOrNull()?.let {
            opening = true
            open(it)
        }
    }
    // 还在等登录补新时用户改了词、点了别的：听用户的
    val stopOpening = {
        finding = false
        if (opening) {
            opening = false
            checking?.cancel()
            pendingOpen?.cancel()
        }
    }
    val pick: (OfficialServiceEntry) -> Unit = { stopOpening(); open(it) }
    val pickDetail: (OfficialServiceEntry) -> Unit = { stopOpening(); showDetail(it) }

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
            fresh == null || !vm.canUse(loaded, fresh) -> showMessage(strings.officialChangedNotice)
            previewAsZone -> zonePick = fresh
            requested -> open(fresh)
            else -> detailPick = fresh
        }
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 顶栏走统一入口 PageScaffold（#833 之后全仓唯一画顶栏的地方）：这一页原来自己拼 Scaffold + GlassTopAppBar，
    // 采样、上报滚动位置这些后来在骨架里修的都没吃到，下滑时顶栏的模糊就丢了
    CompositionLocalProvider(LocalOfficialServicesIcon provides renderIcon) {
        PageScaffold(
            title = strings.officialTitle,
            onBack = onBack,
            scrollBehavior = scrollBehavior,
            actions = topBarActions?.let { block -> { block { url -> stopOpening(); openAfterWarmUp(url) { true } } } },
        ) { page ->
            val glassTop = page.top
            // 两个 Overlay 都放在这一层 Box 里
            Box(Modifier.fillMaxSize()) {
                DropRefresh(
                    refreshing = vm.refreshing,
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
                        else -> PageList(contentPadding = PaddingValues(top = glassTop + 8.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            officialServiceItems(
                                allCategories = categories,
                                categories = shown,
                                results = results,
                                query = query,
                                selected = selected,
                                serviceCount = everything.count { !it.isZone },
                                favorites = favoriteServices,
                                strings = strings,
                                allLabel = common.all,
                                onQueryChange = { stopOpening(); query = it },
                                onSelect = { selected = it },
                                onOpen = pick,
                                onDetail = pickDetail,
                            )
                        }
                    }
                }

                val shownZone = zone ?: preview?.takeIf { previewAsZone && loaded != null }
                val shownDetail = detail ?: preview?.takeIf { !previewAsZone && loaded != null }
                ZoneServicesSheet(shownZone, onDismiss = {
                    zonePick = null
                    if (previewAsZone) preview = null
                }, onOpen = pick, onDetail = pickDetail)
                ServiceInfoSheet(
                    shownDetail,
                    issue = openIssue,
                    favored = { favorites.has(it) },
                    onToggleFavorite = {
                        if (visible.value && !vm.updateFavorite(loaded, it, favorites::toggle))
                            showMessage(strings.officialFavoriteSaveFailed)
                    },
                    autoVpn = { it.campusOnly && offCampus == true },
                    onDismiss = { detailPick = null; preview = null; openRequest = null },
                    // 详情里的「打开」是用户看过提示后的决定：直接开，不再绕回详情
                    onOpen = { s -> stopOpening(); openDirect(s) },
                    onOpenAlt = { s -> stopOpening(); openTarget(s, !(s.campusOnly && offCampus == true)) },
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
    strings: CampusStringsTable,
    allLabel: String,
    onQueryChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onOpen: (OfficialServiceEntry) -> Unit,
    onDetail: (OfficialServiceEntry) -> Unit,
) {
    item(key = "search") {
        SearchField(
            query = query,
            onQueryChange = onQueryChange,
            label = strings.officialSearchLabel(serviceCount),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }
    if (query.isNotBlank()) {
        item(key = "results") {
            if (results.isEmpty()) {
                EmptyState(title = strings.officialSearchEmptyTitle, subtitle = strings.officialSearchEmptySubtitle, modifier = Modifier.fillMaxWidth().padding(top = 48.dp))
            } else {
                SectionCard(title = strings.officialSearchResults, count = results.size) { ServiceGrid(results, onOpen, onDetail) }
            }
        }
    } else {
        if (favorites.isNotEmpty() && selected == ALL) {
            item(key = "favorites") {
                SectionCard(title = strings.officialFavoritesTitle, count = favorites.size) { ServiceGrid(favorites, onOpen, onDetail) }
            }
        }
        item(key = "chips") {
            AppChipTabRow(
                options = listOf(ALL) + allCategories.map { it.name },
                selected = selected,
                onSelect = onSelect,
                label = { if (it == ALL) allLabel else it },
            )
        }
        itemsIndexed(categories, key = { i, c -> "$i-${c.name}" }) { i, c ->
            SectionCard(title = c.name, count = c.services.size, modifier = Modifier.enterOnce()) {
                ServiceGrid(c.services, onOpen, onDetail)
            }
        }
    }
    item(key = "note-login") {
        Text(
            strings.officialFooterNote,
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
    }
}

/** 专区子服务弹层：条目多时（如 40 个四列排十行）会超出高度，必须能滚到底。 */
@Composable
private fun ZoneServicesSheet(zone: OfficialServiceEntry?, onDismiss: () -> Unit, onOpen: (OfficialServiceEntry) -> Unit, onDetail: (OfficialServiceEntry) -> Unit) {
    RoundSheet(zone, onDismiss, title = { it.name }) { shown ->
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
            ServiceGrid(shown.children, { s -> onDismiss(); onOpen(s) }, onDetail)
        }
    }
}

/** 服务详情弹层。 */
@Composable
private fun ServiceInfoSheet(
    detail: OfficialServiceEntry?,
    issue: (OfficialServiceEntry) -> String?,
    favored: (OfficialServiceEntry) -> Boolean,
    onToggleFavorite: (OfficialServiceEntry) -> Unit,
    autoVpn: (OfficialServiceEntry) -> Boolean,
    onDismiss: () -> Unit,
    onOpen: (OfficialServiceEntry) -> Unit,
    onOpenAlt: (OfficialServiceEntry) -> Unit,
) {
    RoundSheet(detail, onDismiss, title = { it.name }) {
        ServiceDetail(
            it,
            issue = issue(it),
            favored = favored(it),
            onToggleFavorite = { onToggleFavorite(it) },
            autoVpn = autoVpn(it),
            onOpen = { if (!it.needsRefresh) onDismiss(); onOpen(it) },
            onOpenAlt = { onDismiss(); onOpenAlt(it) },
        )
    }
}


/** 一个分类：标题、数量和服务宫格，装在一张圆角卡片里。 */
@Composable
private fun SectionCard(title: String, count: Int, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    SolidCard(modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = PaddingValues(start = 8.dp, end = 8.dp, top = 14.dp, bottom = 6.dp)) {
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.width(6.dp))
            Text("$count", style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
        }
        Spacer(Modifier.height(6.dp))
        content()
    }
}

/** 等宽宫格：手机 3 列（避免中文标签断词），宽屏按约 104dp 一格加列；最后一行不足的留空，不拉伸。 */
@Composable
private fun ServiceGrid(services: List<OfficialServiceEntry>, onClick: (OfficialServiceEntry) -> Unit, onLongClick: (OfficialServiceEntry) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = (maxWidth / 104.dp).toInt().coerceIn(3, 8)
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

@Composable
private fun ServiceTile(s: OfficialServiceEntry, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    val strings = CampusStrings.current
    Box(modifier) {
        AppTile(
            SoftIcons.Link.outline, s.name, onClick,
            Modifier.fillMaxWidth().semantics {
                this.onClick(if (s.needsRefresh) strings.officialA11yDetail else strings.officialA11yOpen, null)
                this.onLongClick(strings.officialA11yDetail, null)
                if (s.isZone) stateDescription = strings.officialA11yZoneCount(s.children.size)
            },
            onLongClick = onLongClick,
            art = { ServiceIcon(s, 48.dp) },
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
    val dark = io.github.dzhz.ui.theme.LocalIsDarkTheme.current
    IconTile(DzhzTheme.colors.muted, size = size) {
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

private val ICON_FALLBACK = Color(0xFF2F6BD8)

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
    val strings = CampusStrings.current
    Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp)) {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ServiceIcon(s, 56.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    if (s.department.isNotBlank()) Text(s.department, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
                    val meta = listOfNotNull(
                        strings.officialCampusOnly.takeIf { s.campusOnly },
                        strings.officialZoneServicesCount(s.children.size).takeIf { s.isZone },
                        strings.officialUsesCount(formatOfficialServiceUses(s.clicks)).takeIf { s.clicks > 0 },
                    ).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                }
                AppIconButton(onClick = onToggleFavorite) {
                    io.github.dzhz.ui.controls.Icon(
                        if (favored) androidx.compose.material.icons.Icons.Filled.Star else androidx.compose.material.icons.Icons.Filled.StarBorder,
                        contentDescription = if (favored) strings.officialUnfavoriteDesc else strings.officialFavoriteDesc,
                        tint = if (favored) Color(0xFFF5B400) else DzhzTheme.colors.muted,
                    )
                }
            }
            issue?.let { issue ->
                Spacer(Modifier.height(14.dp))
                NoticeBar(issue, tone = NoticeTone.Danger)
            }
            if (s.description.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(s.description, style = DzhzTheme.type.small)
            }
            if (s.contact.isNotBlank()) {
                val shown = s.contact.displayDirectoryContact()
                // 取不出号码时就不给拨号图标、也不能点（toDialableTel 的约定）。
                val first = firstDialableTel(s.contact)
                Spacer(Modifier.height(12.dp))
                FieldRow(
                    strings.officialContactPhone, shown,
                    if (first != null) Modifier.clip(ContinuousRoundedShape(Corners.Block)).clickable(onClickLabel = strings.officialDialAction) { dial(first) } else Modifier,
                    trailing = if (first == null) null else ({
                        Icon(androidx.compose.material.icons.Icons.Filled.Phone, null, Modifier.size(18.dp), tint = DzhzTheme.colors.accent)
                    }),
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        PillButton(when {
                    s.needsRefresh -> strings.officialBtnRefreshOpen
                    s.isZone -> strings.officialBtnViewZone
                    autoVpn -> strings.officialBtnOpenVpn
                    else -> strings.officialA11yOpen
                }, onClick = onOpen, modifier = Modifier.fillMaxWidth(), primary = true)
        if (!s.isZone && !s.needsRefresh) {
            Spacer(Modifier.height(10.dp))
            // 和上面相反的那条路：校园网判错了也有退路
            PillButton(if (autoVpn) strings.officialBtnOpenDirect else strings.officialBtnOpenVpnAlt, onClick = onOpenAlt, modifier = Modifier.fillMaxWidth(), primary = true, tonal = true)
        }
    }
}
