package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.ui.input.appCombinedClickable
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.data.DataCache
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
import com.xjtu.toolbox.R
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.util.searchRanked
import com.xjtu.toolbox.util.toDialableTel
import com.xjtu.toolbox.util.withXianAreaCode
import com.xjtu.toolbox.webvpn.WebVpnUtil
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private const val ALL = "全部"

/** 移动交大（superapp）首页：顶栏齿轮直开这一页，宫格里没有的入口在移动交大里自己找。 */
private const val SUPERAPP_HOME_URL = "https://superapp.xjtu.edu.cn"

/**
 * 官方服务：学校官方服务入口的宫格页。点服务在内置浏览器里打开，**带着 App 的统一认证
 * 登录态**（TGC 由 BrowserScreen 注入 WebView）：登录态有效时，接入统一认证的服务直接放行。
 *
 * 进页时把统一认证补新一次（[ensureYwtbWebSso]，5 分钟内不重复，前台登录、可能弹短信）：
 * App 各站点会话比 TGC 活得久，不补的话注进去的常是过期的 TGC。补新还没完时点服务会等它跑完再开。
 * 清单见 [OfficialServicesViewModel]：先出缓存再刷新，令牌失效自动重登一网通办（同 6.3.0「移动交大」）。
 */
@Composable
fun OfficialServicesScreen(
    site: SiteSession,
    manager: SessionManager?,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    val vm: OfficialServicesViewModel = viewModel { OfficialServicesViewModel(site) { accountId -> DataCache(context, accountId) } }
    val authExpiry = LocalAuthExpiry.current
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.OfficialServices, onBack) } }
    LaunchedEffect(vm.toast) {
        vm.toast?.let { Toast.makeText(context, it, Toast.LENGTH_SHORT).show(); vm.toast = null }
    }
    // 进页先把统一认证的登录态补新；补不上（没网、取消了短信验证）也照样能点，网页里还能自己登录
    val scope = rememberCoroutineScope()
    var warmUp by remember { mutableStateOf<Job?>(null) }
    LaunchedEffect(manager) {
        warmUp = manager?.let { m ->
            scope.launch {
                try {
                    m.ensureYwtbWebSso()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("OfficialServices", "web SSO warm-up failed: ${e.message}")
                }
            }
        }
    }
    // 补新途中点了服务：等它跑完再开，注进浏览器的才是新的 TGC；连点只开一次
    var pendingOpen by remember { mutableStateOf<Job?>(null) }
    val openUrl: (String) -> Unit = { url ->
        if (pendingOpen?.isActive != true) pendingOpen = scope.launch { warmUp?.join(); onOpen(url) }
    }

    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf(ALL) }
    var zone by remember { mutableStateOf<OfficialService?>(null) }
    var detail by remember { mutableStateOf<OfficialService?>(null) }

    // null = 缓存也没有、接口还没回来（或失败）：下面分别出骨架屏 / 整页报错
    val loaded = vm.categories
    val categories = loaded.orEmpty()
    // 搜索要搜到专区里的子服务；同一服务挂在多个分类下只出一次
    val everything = remember(categories) {
        // 按「名称 + 地址 + 访问方式」去重：同一服务跨分类只出一次，共用地址但名称或校内标记不同的条目都留着
        categories.flatMap { c -> c.services.flatMap { listOf(it) + it.children } }
            .distinctBy { Triple(it.name, it.url.ifEmpty { it.id }, it.campusOnly) }
    }
    val results = remember(everything, query) { everything.searchRanked(query, OfficialService::searchFields) }
    // 收藏（#959）：只存本机，按收藏先后排；清单里已经没有的服务不显示
    val favorites = remember { ServiceFavorites() }
    val favoriteServices = remember(everything, favorites.keys) {
        val byKey = everything.associateBy { favoriteKey(it) }
        favorites.keys.mapNotNull { byKey[it] }
    }
    // 分类胶囊：选中某一类只画这一类；在线清单替换后原选择不在了就回到「全部」
    val shown = if (selected == ALL) categories else categories.filter { it.name == selected }.ifEmpty { categories }
    LaunchedEffect(categories.map { it.name }) {
        if (selected != ALL && categories.none { it.name == selected }) selected = ALL
    }
    // 只能校内访问的服务：App 判定在校外（全局走 WebVPN）时换成网关地址。
    // 用 collectAsState 订阅访问模式：切换校内外时按钮文字和实际打开方式会一起刷新，不会各说各话。
    val accessMode by (manager?.currentAccessMode ?: remember { kotlinx.coroutines.flow.MutableStateFlow(AccessMode.NORMAL) }).collectAsState()
    val offCampus = { accessMode == AccessMode.WEBVPN }
    val target = { s: OfficialService, viaVpn: Boolean -> if (viaVpn) WebVpnUtil.toVpnUrl(s.url) else s.url }
    // 内置浏览器打不开的入口（微信小程序、校外明文地址）先进详情，让用户看到原因再决定
    val openDirect: (OfficialService) -> Unit = { s ->
        if (s.isZone) zone = s else openUrl(target(s, s.campusOnly && offCampus()))
    }
    val open: (OfficialService) -> Unit = { s ->
        if (s.openIssue != null) { zone = null; detail = s } else openDirect(s)
    }
    val showDetail: (OfficialService) -> Unit = { s -> zone = null; detail = s }

    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 顶栏走统一入口 PageScaffold（#833 之后全仓唯一画顶栏的地方）：这一页原来自己拼 Scaffold + GlassTopAppBar，
    // 采样、上报滚动位置这些后来在骨架里修的都没吃到，下滑时顶栏的模糊就丢了
    PageScaffold(
        title = "官方服务",
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        actions = {
            // 齿轮：直接进移动交大（superapp）。走 openUrl 才会先等统一认证补新、再由内置浏览器
            // 注入 TGC，登录态有效时免密进移动交大；宫格之外的入口（专区、临时活动）在这里自己找。
            CouiToolbarActionButton(onClick = { openUrl(SUPERAPP_HOME_URL) }) {
                // 交大齿轮（18 齿，res/drawable/ic_superapp_gear.xml）：校徽主体就是齿轮环绕铁砧铁锤链条与书籍，
                // 顶栏这一颗只取齿轮圈，比通用 Material 齿轮更有「学校」味。用 Icon 才会跟主题变色，矢量里的白色只是占位
                Icon(
                    painter = painterResource(R.drawable.ic_superapp_gear),
                    contentDescription = "在浏览器打开移动交大",
                    modifier = Modifier.size(22.dp),
                )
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
        ZoneServicesSheet(zone, onDismiss = { zone = null }, onOpen = open, onDetail = showDetail)
        ServiceInfoSheet(
            detail,
            favored = detail?.let { favorites.has(it) } == true,
            onToggleFavorite = { favorites.toggle(it) },
            autoVpn = detail?.let { it.campusOnly && offCampus() } == true,
            onDismiss = { detail = null },
            // 详情里的「打开」是用户看过提示后的决定：直接开，不再绕回详情
            onOpen = openDirect,
            onOpenAlt = { s -> openUrl(target(s, !(s.campusOnly && offCampus()))) },
        )
        }
    }
}

/** 宫格页的列表内容：搜索、分类胶囊、分类卡片与页尾说明。 */
private fun LazyListScope.officialServiceItems(
    /** 全部分类：生成筛选胶囊（选中一类后其他胶囊也得在）。 */
    allCategories: List<OfficialCategory>,
    /** 当前要画的分类（「全部」或选中的那一类）。 */
    categories: List<OfficialCategory>,
    results: List<OfficialService>,
    query: String,
    selected: String,
    serviceCount: Int,
    /** 收藏的服务（#959），排在分类前面；空就不画。 */
    favorites: List<OfficialService>,
    onQueryChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onOpen: (OfficialService) -> Unit,
    onDetail: (OfficialService) -> Unit,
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
private fun ZoneServicesSheet(zone: OfficialService?, onDismiss: () -> Unit, onOpen: (OfficialService) -> Unit, onDetail: (OfficialService) -> Unit) {
    OverlayBottomSheet(show = zone != null, title = zone?.name.orEmpty(), onDismissRequest = onDismiss) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 12.dp).verticalScroll(rememberScrollState())) {
            zone?.let { ServiceGrid(it.children, { s -> onDismiss(); onOpen(s) }, onDetail) }
        }
    }
}

/** 服务详情弹层。 */
@Composable
private fun ServiceInfoSheet(
    detail: OfficialService?,
    favored: Boolean,
    onToggleFavorite: (OfficialService) -> Unit,
    autoVpn: Boolean,
    onDismiss: () -> Unit,
    onOpen: (OfficialService) -> Unit,
    onOpenAlt: (OfficialService) -> Unit,
) {
    OverlayBottomSheet(show = detail != null, title = detail?.name.orEmpty(), onDismissRequest = onDismiss) {
        detail?.let {
            ServiceDetail(
                it,
                favored = favored,
                onToggleFavorite = { onToggleFavorite(it) },
                autoVpn = autoVpn,
                onOpen = { onDismiss(); onOpen(it) },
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
private fun ServiceGrid(services: List<OfficialService>, onClick: (OfficialService) -> Unit, onLongClick: (OfficialService) -> Unit) {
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
private fun ServiceTile(s: OfficialService, modifier: Modifier, onClick: () -> Unit, onLongClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .appCombinedClickable(onClickLabel = "打开", onLongClickLabel = "服务详情", onLongClick = onLongClick, onClick = onClick)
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
private fun ServiceIcon(s: OfficialService, size: Dp) {
    var loaded by remember(s.icon) { mutableStateOf(false) }
    val dark = com.xjtu.toolbox.ui.theme.LocalIsDarkTheme.current
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(if (dark) ICON_PLATE_DARK else ICON_PLATE),
        contentAlignment = Alignment.Center,
    ) {
        if (!loaded) Text(s.name.take(1), fontSize = (size.value * 0.4f).sp, fontWeight = FontWeight.SemiBold,
            color = if (dark) ICON_FALLBACK_DARK else ICON_FALLBACK)
        if (s.icon != null) AsyncImage(
            model = s.icon,
            contentDescription = null,
            colorFilter = if (dark) ICON_DARK_FILTER else null,
            modifier = Modifier.size(size * 0.68f),
            onState = { loaded = it is AsyncImagePainter.State.Success },
        )
    }
}

/**
 * 取联系串里的第一个可拨号码。
 *
 * 校方的联系串两种写法都有：「138 1234 5678」（空格是号码内分组）和
 * 「13812345678 13912345678」（空格分隔两个完整号码）。不能一律按空格切，也不能一律
 * 抹掉——这里先按「/、,；或」分号段，再判断空格隔开的是不是多个完整号码（每段 ≥7 位数字）。
 * 不是就当号码内分组，整段交给 [toDialableTel] 规整（它会补 029、处理 +86）。
 */
private fun firstDialableTel(contact: String): String? {
    for (chunk in contact.split(Regex("""[,，、/;；|]|或"""))) {
        val groups = chunk.trim().split(Regex("""[\s\u3000]+""")).filter { it.isNotBlank() }
        val multipleNumbers = groups.size > 1 && groups.all { g -> g.count(Char::isDigit) >= 7 }
        for (candidate in if (multipleNumbers) groups else listOf(chunk)) {
            val dialable = candidate.toDialableTel()
            if (dialable.isNotBlank()) return dialable
        }
    }
    return null
}

/** 收藏用的键：名称 + 地址（没有地址的专区用 id），清单刷新后还能对上。 */
private fun favoriteKey(s: OfficialService): String = s.name + "|" + s.url.ifEmpty { s.id }

/** 收藏的官方服务（#959），只存本机，新收藏的排后面。 */
private class ServiceFavorites {
    private val store = com.xjtu.toolbox.platform.keyValueStore("official_service_favorites")
    var keys by mutableStateOf(store.getString(KEY).orEmpty().split('\n').filter { it.isNotBlank() })
        private set

    fun has(s: OfficialService) = favoriteKey(s) in keys

    fun toggle(s: OfficialService) {
        val k = favoriteKey(s)
        keys = if (k in keys) keys - k else keys + k
        store.putString(KEY, keys.joinToString("\n").ifEmpty { null })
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
internal fun formatUses(n: Int): String {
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
    s: OfficialService,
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
                        "${formatUses(s.clicks)} 次使用".takeIf { s.clicks > 0 },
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
            s.openIssue?.let { issue ->
                Spacer(Modifier.height(14.dp))
                Text(issue, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.error)
            }
            if (s.description.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(s.description, style = MiuixTheme.textStyles.body2)
            }
            if (s.contact.isNotBlank()) {
                val shown = s.contact.withXianAreaCode()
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
                    s.isZone -> "查看专区"
                    autoVpn -> "经 WebVPN 打开"
                    else -> "打开"
                },
                color = MiuixTheme.colorScheme.onPrimary,
            )
        }
        if (!s.isZone) {
            Spacer(Modifier.height(10.dp))
            // 和上面相反的那条路：校园网判错了也有退路
            Button(onClick = onOpenAlt, modifier = Modifier.fillMaxWidth(), colors = appTonalButtonColors()) {
                Text(if (autoVpn) "直接打开（已连校园网）" else "通过 WebVPN 打开（校外）")
            }
        }
    }
}
