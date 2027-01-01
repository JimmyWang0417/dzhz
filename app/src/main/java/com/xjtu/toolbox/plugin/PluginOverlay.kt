package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.PreferenceItem
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import io.github.dzhz.ui.controls.TextLink
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Menu
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.platform.LocalUriHandler
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.plugin.api.UiEmptyNode
import com.xjtu.toolbox.plugin.api.UiLoadingNode
import com.xjtu.toolbox.plugin.api.UiNode
import io.github.dzhz.ui.glass.GlassTopAppBar
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.glassSource
import io.github.dzhz.ui.glass.rememberPageGlass
import io.github.dzhz.ui.glass.reportScrollToTopBar
import io.github.dzhz.ui.glass.tabContentPadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.dzhz.ui.nav.RecedingBody
import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.feedback.overScrollVertical
import com.xjtu.toolbox.app.l10n.AppStrings

/** 全局"要打开哪个插件页"的信号；设置页写它，[PluginPageOverlayHost] 读它。 */
internal object PluginOverlay {
    /** [window]：在哪个窗口里打开的（`AppWindow.id`），只画在那个窗口里；那个窗口关了它也跟着关。 */
    data class Request(val pluginId: String, val pageId: String, val window: String = com.xjtu.toolbox.main.AppWindow.MAIN)

    var current by mutableStateOf<Request?>(null)
        private set

    /**
     * 「打开插件管理页」的请求标志，由 [com.xjtu.toolbox.main.AppRoot] 读走并转成路由
     * `AppRoute.Plugins`。插件管理页本身在导航栈里，不再是覆盖层。
     * [listDemo] 为 true 时用假数据，只看版式。
     */
    var listOpen by mutableStateOf(false)
        private set

    var listDemo by mutableStateOf(false)
        private set

    /** 「打开插件管理」该由哪个窗口来开（`AppWindow.id`）；发请求那一刻在前台的那个。 */
    var listWindow by mutableStateOf(com.xjtu.toolbox.main.AppWindow.MAIN)
        private set

    fun openList(demo: Boolean = false, window: String = activeWindow()) {
        listDemo = demo
        listWindow = window
        listOpen = true
    }

    /** 标记「已经在开路由了」，避免 AppRoot 重复消费同一次请求。 */
    fun consumeListRequest() {
        listOpen = false
    }

    fun closeList() {
        listOpen = false
    }

    fun open(pluginId: String, pageId: String, window: String = activeWindow()) {
        current = Request(pluginId, pageId, window)
    }

    private fun activeWindow(): String = com.xjtu.toolbox.main.AppWindows.active?.id ?: com.xjtu.toolbox.main.AppWindow.MAIN

    /** 窗口关掉时收起它打开的插件页，不留到别的窗口里冒出来。 */
    fun closeOwnedBy(window: String) {
        if (current?.window == window) current = null
        if (listOpen && listWindow == window) listOpen = false
    }

    fun close() {
        current = null
    }

    fun closeAll() {
        current = null
        listOpen = false
    }
}

/**
 * 把插件公开页压进导航栈的入口；由 `AppRoot` 注入（它手上有 router）。
 * 没注入时退回覆盖层，至少点得开。
 */
internal object PluginLauncher {
    var openRoute: ((pluginId: String, pageId: String) -> Unit)? = null

    /** 打开某个插件的详情页（设置里的插件列表也用它）。 */
    var openDetail: ((pluginId: String) -> Unit)? = null

    /** 打开 web 插件那一页（内置浏览器）。 */
    var openWeb: ((pluginId: String) -> Unit)? = null

    /** 打开某个插件的工具列表。 */
    var openTools: ((pluginId: String) -> Unit)? = null
}

/**
 * 全屏插件页宿主：标准顶栏 + 插件返回的界面树。
 *
 * 插件那边一个 Compose 类都没有——它只交回数据（[UiNode]），这里用盒子自己的组件画。
 * 所以不存在跨 classloader 的类型身份问题，插件也不必自带 Compose / lifecycle / 协程。
 *
 * 这里不放导航栈：插件页是覆盖层，返回键先关它；账号切换由 [AppRoot] 调 [PluginOverlay.close]。
 * 插件管理页（列表 / 详情）不在这儿，它走路由 `AppRoute.Plugins`。
 */
@Composable
internal fun PluginPageOverlayHost(window: String) {
    // 插件管理页（列表/详情）走路由，不在这里画；这里只剩插件自己的公开页兜底
    val request = PluginOverlay.current?.takeIf { it.window == window } ?: return
    PluginPageScreen(request.pluginId, request.pageId) { PluginOverlay.close() }
}

/**
 * 插件页本体。两条入口共用：设置里的覆盖层（[PluginPageOverlayHost]），
 * 以及 `AppRoute.Plugin` 压进导航栈的那一页。
 */
@Composable
internal fun PluginPageScreen(pluginId: String, pageId: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val manager = remember { PluginManager.get(context) }
    val uriHandler = LocalUriHandler.current
    val glass = rememberPageGlass()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    // 位置要报给顶栏：只靠嵌套滚动估，往下滑时估计值先归零，内容还压在顶栏下面模糊就没了
    val scroll = io.github.dzhz.ui.glass.rememberReportedScrollState(scrollBehavior)

    val record = manager.records.firstOrNull { it.id == pluginId }
    val pages = record?.manifest?.pages.orEmpty()

    // 侧栏切页只改这个 id，不动路由；路由带进来的 page 是初始值
    var currentPageId by remember(pluginId, pageId) {
        mutableStateOf(pageId.ifBlank { pages.firstOrNull()?.id.orEmpty() })
    }
    var navOpen by remember { mutableStateOf(false) }

    var opened by remember(pluginId, currentPageId) { mutableStateOf<OpenedPluginPage?>(null) }
    var error by remember(pluginId, currentPageId) { mutableStateOf<String?>(null) }
    var tick by remember(pluginId, currentPageId) { mutableIntStateOf(0) }

    BackHandler(enabled = true) {
        // 侧栏开着时返回先收侧栏
        if (navOpen) navOpen = false else onBack()
    }

    LaunchedEffect(pluginId, currentPageId) {
        val result = withContext(Dispatchers.IO) {
            runCatching {
                // 冷启动直接从路由进来时还没人读过 registry，先刷一遍再取页面
                manager.refresh()
                // 路由没带 page（插件的一级公开页）：用它清单里的第一页
                val target = currentPageId.ifBlank {
                    manager.records.firstOrNull { it.id == pluginId }
                        ?.manifest?.pages?.firstOrNull()?.id.orEmpty()
                }
                manager.openPage(pluginId, target)
            }
        }
        val page = result.getOrNull()
        if (page != null) {
            opened = page
            // 第一次冷启动补上实际页面 id，侧栏才有选中项（会再触发一次本 effect，无所谓）
            if (currentPageId.isEmpty()) {
                currentPageId = manager.records.firstOrNull { it.id == pluginId }
                    ?.manifest?.pages?.firstOrNull()?.id.orEmpty()
            }
        } else {
            error = result.exceptionOrNull()?.message ?: AppStrings.current.pluginDisabledOrMissing
        }
    }

    val page = opened

    // 插件画图时要用宿主主题（isDarkTheme / primaryColor）；没注入就一直是 false + 0
    val darkTheme = LocalIsDarkTheme.current
    val primaryArgb = DzhzTheme.colors.accent.toArgb()
    LaunchedEffect(page, darkTheme, primaryArgb) {
        val openedPage = page ?: return@LaunchedEffect
        openedPage.runtime.applyTheme(darkTheme, primaryArgb)
        // 第一次 render 时主题还没注入，改完要再要一次树，插件才读得到
        tick++
    }

    // 插件改完状态调 invalidate()，这里切回主线程重要一次树；插件从任意线程调都行
    DisposableEffect(page) {
        if (page == null) {
            onDispose { }
        } else {
            page.page.attachInvalidator { mainHandler.post { tick++ } }
            page.page.onStart()
            page.page.onResume()
            onDispose {
                page.page.attachInvalidator(null)
                page.page.onPause()
                page.page.onStop()
                page.page.onDestroy()
            }
        }
    }

    // 树每帧重新要一次：插件把数据放在自己的字段里，render() 只是把字段组装成节点
    val tree: UiNode? = remember(page, tick) {
        page?.let { p ->
            runCatching { p.page.render() }.getOrElse {
                UiEmptyNode(AppStrings.current.pluginRenderFailed, it.message ?: it.javaClass.simpleName)
            }
        }
    }

    val title = page?.page?.title()?.takeIf { it.isNotBlank() }
        ?: page?.title
        ?: record?.manifest?.name
        ?: AppStrings.current.pluginDefaultTitle

    val onAction: (String, String?) -> Unit = remember(page) {
        { actionId, value ->
            page?.let { p -> runCatching { p.page.onAction(actionId, value) } }
            Unit
        }
    }

    Box(Modifier.fillMaxSize()) {
        AppPageScaffold(
            topBar = {
                GlassTopAppBar(
                    title = title,
                    glass = glass,
                    scrollBehavior = scrollBehavior,
                    onBack = onBack,
                    actions = {
                        // 「加到主页 / 已在主页」：这一页在清单里允许当快捷方式（默认允许）才出现。
                        // 加过是对号，没加是加号，点一下就切换。
                        val pageMeta = pages.firstOrNull { it.id == currentPageId }
                        if (record != null && pageMeta != null && pageMeta.shortcut) {
                            val service = remember(record, pageMeta) { pluginPageService(record, pageMeta) }
                            val onHome = rememberOnHome(service.route.id)
                            GlassToolbarActionButton(
                                onClick = {
                                    if (onHome) HomeShortcuts.remove(context, service.route.id) else HomeShortcuts.add(context, service)
                                    showBriefMessage(if (onHome) AppStrings.current.pluginRemovedFromHome else AppStrings.current.pluginAddedToHome)
                                },
                            ) {
                                Icon(
                                    if (onHome) Icons.Default.Check else Icons.Default.Add,
                                    contentDescription = if (onHome) AppStrings.current.pluginOnHome else AppStrings.current.pluginAddToHome,
                                )
                            }
                        }
                        // 只有一个页面的插件没什么可导航的，不显示目录按钮
                        if (pages.size > 1) {
                            GlassToolbarActionButton(onClick = { navOpen = true }) {
                                Icon(Icons.Default.Menu, contentDescription = AppStrings.current.pluginMenuTitle)
                            }
                        }
                    },
                )
            },
            recedeBody = false,
        ) { padding ->
            // 只在「加载 → 内容」「内容 → 错误」这种状态切换时淡入淡出。
            // 插件 invalidate 只是树变了、状态没变，直接更新，不会整页闪一下。
            val state = when {
                error != null -> "error"
                tree == null -> "loading"
                else -> "content"
            }
            // 滚动容器放在 Crossfade 外面：里面被无界约束量过就滚不动了
            Box(Modifier.fillMaxSize().glassSource(glass)) { RecedingBody { Column(
                modifier = Modifier
                    .fillMaxSize()
                    // 高度变化（加载态 → 长页面）平滑过渡
                    .animateContentSize()
                    // 插件页正文也能折叠顶栏；内容不够一屏时不会误折叠
                    .reportScrollToTopBar(scroll, scrollBehavior)
                    .verticalScroll(scroll)
                    .overScrollVertical()
                    .padding(tabContentPadding(padding))
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Crossfade(
                    targetState = state,
                    animationSpec = tween(180),
                    label = "pluginState",
                ) { current ->
                    when (current) {
                        "error" -> PluginUiTree(UiEmptyNode(AppStrings.current.pluginLoadFailed, error.orEmpty()), onAction)
                        "loading" -> PluginUiTree(UiLoadingNode(AppStrings.current.pluginLoading), onAction)
                        // 根节点撑满可用宽度，插件根 Column 的 alignment 才是相对整页的
                        else -> tree?.let { PluginUiTree(it, onAction, Modifier.fillMaxWidth(), renderRevision = tick) }
                    }
                }
            } } }
        }

        PluginNavSheet(
            open = navOpen,
            pages = pages,
            selectedPageId = currentPageId,
            version = record?.versionName.orEmpty(),
            pluginId = pluginId,
            author = record?.manifest?.author.orEmpty(),
            projectUrl = record?.manifest?.projectUrl.orEmpty(),
            onSelect = { id ->
                navOpen = false
                if (id != currentPageId) currentPageId = id
            },
            onOpenProject = {
                navOpen = false
                runCatching { uriHandler.openUri(record?.manifest?.projectUrl.orEmpty()) }
            },
            onOpenSettings = {
                navOpen = false
                PluginLauncher.openDetail?.invoke(pluginId)
            },
            onDismiss = { navOpen = false },
        )
    }
}

/**
 * 插件自己的导航目录。来自清单里的 `pages[]`：有 `group` 的页面归到同名的一级里（可折叠），
 * 没有 `group` 的是顶级条目。底部是插件信息。
 */
@Composable
private fun PluginNavSheet(
    open: Boolean,
    pages: List<PluginPageManifest>,
    selectedPageId: String,
    version: String,
    pluginId: String,
    author: String,
    projectUrl: String,
    onSelect: (String) -> Unit,
    onOpenProject: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    // 一级分组默认展开；记住用户收起了哪几个
    val collapsed = remember { mutableStateMapOf<String, Boolean>() }
    RoundSheet(show = open, title = AppStrings.current.pluginMenuTitle, halfFirst = false, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            pages.filter { it.group.isNotBlank() }.groupBy { it.group }.forEach { (group, items) ->
                val shown = collapsed[group] != true
                SolidCard(Modifier.fillMaxWidth()) {
                    ExpandRow(group, shown, { collapsed[group] = shown }) { Column { items.forEach { NavPageRow(it, it.id == selectedPageId) { onSelect(it.id) } } } }
                }
            }
            val single = pages.filter { it.group.isBlank() }
            if (single.isNotEmpty()) SolidCard(Modifier.fillMaxWidth()) { single.forEach { NavPageRow(it, it.id == selectedPageId) { onSelect(it.id) } } }
            Text(
                AppStrings.current.pluginMetaAuthor(version, pluginId, author), Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
            )
            Row(Modifier.padding(horizontal = 6.dp)) {
                if (projectUrl.isNotBlank()) TextLink(AppStrings.current.pluginProjectUrl, onOpenProject)
                TextLink(AppStrings.current.pluginSettingsLink, onOpenSettings)
            }
        }
    }
}

@Composable
private fun NavPageRow(page: PluginPageManifest, selected: Boolean, onClick: () -> Unit) =
    PreferenceItem(page.title.ifBlank { page.id }, selected = selected, onClick = onClick)
