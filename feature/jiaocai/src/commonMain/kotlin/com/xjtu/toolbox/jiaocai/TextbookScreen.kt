package com.xjtu.toolbox.jiaocai

import io.github.dzhz.ui.glass.PageScaffold

import io.github.dzhz.ui.adaptive.readableWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai1.Jiaocai1BrowseContent
import com.xjtu.toolbox.jiaocai1.Jiaocai1Cache
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageImages
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfContent
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1UsageNotice
import com.xjtu.toolbox.jiaocai1.Jiaocai1ViewModel
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.page.AppTabPager
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/**
 * 教材合并入口：应用里原本有三个各管一摊的「教材」页
 * （教材中心 `JiaocaiScreen`、教材全文库 `Jiaocai1Screen`），现在收进同一个页面，
 * 用 [AppTabPager] 横滑切三栏：
 *
 * - **查教材**：某门课配什么书（全校范围），教材中心检索；搜索框为空时额外挂一段
 *   「本学期我的教材」（读 `schedule_textbooks_$term` 缓存，只列出来）；
 * - **书架**：教材全文库的书架，打开过的书连阅读进度一起记着；
 * - **全文库**：读书。关键词为空、也没选分类时先看中图法分类树，
 *   选中分类或输入关键词后切到检索结果——不再是两个平行标签，是同一栏内的两种状态。
 *
 * 全文库只认 IP、不走 CAS，校外大概率打不开；这在全文库那一栏自己的空态/错误文案里说明，
 * 不在这一层重复处理。
 *
 * @param initialTab 默认打开哪一栏：0=查教材，1=书架，2=全文库。旧路由 `JIAOCAI`/`JIAOCAI1`
 *   分别落在 0 和 2 上，靠 `:app` 的 `jiaocai/AppJiaocai.kt`（它把宿主能力填成下面那几条端口）
 *   与 `:core` 的 `jiaocai1/Jiaocai1Screen.kt` 这两个薄包装接住。
 */
@Composable
fun TextbookScreen(
    source: JiaocaiSource,
    termTextbooks: JiaocaiTermTextbooks,
    /** 全文库那一半（页图取数 + 书架 + 分类树缓存）。 */
    jiaocai1Source: Jiaocai1Source? = null,
    jiaocai1Shelf: Jiaocai1ShelfStore? = null,
    jiaocai1Cache: Jiaocai1Cache? = null,
    onBack: () -> Unit,
    onOpenBook: (ssno: String, title: String) -> Unit,
    initialTab: Int = 0,
    initialKeyword: String = "",
    authExpiredRoute: AppRoute = AppRoute.Jiaocai,
    onImportPdf: (() -> Unit)? = null,
    /** 全文库来源换了（登录、退出）就换一个值：ViewModel 认建它时的来源，不换会一直用旧的。 */
    libraryKey: String = "",
    onUnavailableLibrary: (() -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val jiaocaiVm: JiaocaiViewModel = viewModel { JiaocaiViewModel() }
    jiaocaiVm.bind(source)
    // jiaocai1（全文库）那一半也在共享内核：取数/页字节、书架、分类树缓存都是端口，由宿主决定填
    // 什么（Android 是 Room DAO + DataCache，桌面是 JSON 落盘 + 没有缓存），页图解码在 `:core`。
    // 宿主没填（serve 形态）时整半不建：见 `jiaocai1Source` 的说明。
    val lib = jiaocai1Source?.let { s -> jiaocai1Shelf?.let { shelf -> s to shelf } }
    val jiaocai1Vm: Jiaocai1ViewModel? = lib?.let { (libSource, libShelf) ->
        viewModel(key = "jiaocai-library$libraryKey") { Jiaocai1ViewModel(libSource, libShelf, jiaocai1Cache) }
    }
    jiaocai1Vm?.bind()
    val jiaocai1Images = lib?.let { (libSource, _) -> remember(libSource) { Jiaocai1PageImages(libSource) } }

    val strings = JiaocaiStrings.current
    val tabs = if (lib != null || onUnavailableLibrary != null) {
        listOf(strings.tabCatalog, strings.tabShelf, strings.tabLibrary)
    } else {
        listOf(strings.tabCatalog)
    }
    var selectedTab by rememberSaveable { mutableIntStateOf(initialTab.coerceIn(0, tabs.lastIndex)) }
    val selectTab: (Int) -> Unit = { index ->
        if (index > 0 && onUnavailableLibrary != null) onUnavailableLibrary()
        else selectedTab = index
    }
    // 全文库使用声明：只有真正切到「书架 / 全文库」时才确认，不挡住默认入口「查教材」。
    if (lib != null && selectedTab > 0) {
        Jiaocai1UsageNotice(onDecline = { if (initialTab > 0) onBack() else selectedTab = 0 })
    }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.screenTitle) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(strings.pidaiFilterTab, tabs.getOrNull(selectedTab))
            when (selectedTab) {
                0 -> {
                    filter(strings.pidaiFilterSearch, jiaocaiVm.keyword)
                    jiaocaiVm.selected?.let { note(strings.pidaiViewingTextbook(it.title, it.author, it.summary)) }
                    if (jiaocaiVm.books.isNotEmpty()) {
                        section(strings.pidaiSectionCatalogResults, jiaocaiVm.books, max = 20) { "${it.title}｜${it.author}" }
                    }
                }
                1 -> {
                    val shelf = jiaocai1Vm?.shelf?.value.orEmpty()
                    section(strings.tabShelf, shelf, max = 20) { "${it.title}｜${it.author}" }
                }
                else -> {
                    val libVm = jiaocai1Vm
                    if (libVm != null) {
                        filter(strings.pidaiFilterSearch, libVm.keyword)
                        if (libVm.clsName.isNotBlank()) filter(strings.pidaiFilterCategory, libVm.clsName)
                        if (libVm.books.isNotEmpty()) {
                            section(strings.pidaiSectionLibraryResults, libVm.books, max = 20) { "${it.title}｜${it.author}｜${it.publishDate}" }
                        }
                    }
                }
            }
        }
    }

    LaunchedEffect(initialKeyword, jiaocai1Vm) {
        val libVm = jiaocai1Vm ?: return@LaunchedEffect
        if (initialKeyword.isNotBlank() && libVm.result == null) {
            libVm.keyword = initialKeyword
            selectedTab = 2
            libVm.search(1)
        }
    }

    // 会话过期交给导航层（[LocalAuthExpiry]），两个 ViewModel 各走各的。
    if (jiaocaiVm.authExpired) {
        LaunchedEffect(Unit) {
            jiaocaiVm.authExpired = false
            authExpiry.onAuthExpired(authExpiredRoute, onBack)
        }
    }
    if (jiaocai1Vm?.authExpired == true) {
        LaunchedEffect(Unit) {
            jiaocai1Vm.authExpired = false
            authExpiry.onAuthExpired(authExpiredRoute, onBack)
        }
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.screenTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomContent = {
            if (tabs.size > 1) io.github.dzhz.ui.page.DockedPageTabs(
                tabs = tabs,
                selectedTabIndex = selectedTab,
                onTabSelected = selectTab,
            )
        },
    ) { page ->
        // 只有一栏（没有全文库）时不挂分栏
        Box(Modifier.fillMaxSize()) {
        // 宽屏不再整页限宽 720：三栏里的书目卡片分列铺开
        Column(
            Modifier

                .fillMaxSize()

        ) {
            // 三栏顶上都是不滚动的检索框 / 分类条，整栏让出顶栏高度，不压到玻璃后面
            AppTabPager(
                pageCount = if (lib != null) tabs.size else 1,
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier.fillMaxSize(),
            ) { tabIndex ->
              Box(Modifier.fillMaxSize().padding(top = page.top)) {
                when (tabIndex) {
                    0 -> JiaocaiSearchContent(
                        source = source,
                        termTextbooks = termTextbooks,
                        jiaocai1 = jiaocai1Source,
                        vm = jiaocaiVm,
                        onOpenFullText = onOpenBook,
                        modifier = Modifier.fillMaxSize(),
                    )
                    // 1 / 2 两页只在有全文库那一半时才会被划到（`pageCount = tabs.size`）：
                    // 没有那一半时只有一页。这里的判空是给编译器看的，不是给用户看的。
                    1 -> if (jiaocai1Vm != null && jiaocai1Images != null) {
                        Jiaocai1ShelfContent(
                            vm = jiaocai1Vm,
                            images = jiaocai1Images,
                            onOpenBook = onOpenBook,
                            onImportPdf = onImportPdf,
                        )
                    }
                    else -> if (jiaocai1Vm != null && jiaocai1Images != null) {
                        Jiaocai1BrowseContent(
                            vm = jiaocai1Vm,
                            images = jiaocai1Images,
                            onOpenBook = onOpenBook,
                        )
                    }
                }
              }
            }
        }
        }
    }
}
