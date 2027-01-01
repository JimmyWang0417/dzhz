package com.xjtu.toolbox.jiaocai1

import androidx.compose.foundation.layout.Arrangement
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppFilterChip
import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.Brights
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalContentColor
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.BookCover
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.ClosableChip
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onClick
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.controls.PillButton
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.LibraryBooks
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.lists.rememberRetainedLazyListState
import io.github.dzhz.ui.lists.rememberRetainedLazyStaggeredGridState
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.adaptive.readableWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.launch
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStringsTable
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.ui.components.BelowTopBar
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.page.AppTabPager
import kotlin.time.Clock
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.rememberZoomOrigin
import com.xjtu.toolbox.util.campusDateTimeOf
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/**
 * 教材全文库那一屏（书架 + 五种字段检索 + 中图法分类树）。
 * 进阅读器走独立路由，浏览态活在本页 ViewModel 上，返回不丢。
 *
 * ## 它与 `:app` 那个 `Jiaocai1Screen` 是什么关系
 *
 * `:app` 的 `AppRoute.Jiaocai1` 落在 `jiaocai.TextbookScreen`（合并了「查教材 / 书架 /
 * 全文库」三栏的页面）的**第三栏**，那个页面属于 `jiaocai` 域。`jiaocai1` 域自己要交付的是**这一屏**：
 *
 * - 书架（含阅读进度与「移出」）；
 * - 全文库（关键词检索 / 中图法分类浏览交替）。
 *
 * 两栏的内容区就是下面那两个 `internal` 组合函数（`:feature:jiaocai` 的 `TextbookScreen` 也调它们，
 * 一份代码两处用）—— 桌面端这条路由只画这两栏，不假装有「查教材」那一栏（它的取数还在
 * `jiaocai` 域里）。默认落在**全文库**那一栏，与 `:app` 的 `initialTab = 2` 同一条口径。
 */
@Composable
fun Jiaocai1LibraryScreen(
    vm: Jiaocai1ViewModel,
    images: Jiaocai1PageImages,
    onBack: () -> Unit,
    onOpenBook: (ssno: String, title: String) -> Unit,
    onImportPdf: (() -> Unit)? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    // 与 TextbookScreen 同一条口径：登录失效时留在这一页，书架照常可用
    SideEffect { vm.relogin = { authExpiry.relogin(AppRoute.Jiaocai1) } }
    Jiaocai1UsageNotice(onDecline = onBack)

    val strings = JiaocaiStrings.current
    var selectedTab by rememberSaveable { mutableIntStateOf(1) }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.libraryScreenTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomContent = {
                    io.github.dzhz.ui.page.DockedPageTabs(
                        tabs = listOf(strings.tabShelf, strings.tabLibrary),
                        selectedTabIndex = selectedTab,
                        onTabSelected = { selectedTab = it },
                    )
                },
    ) { page ->
        // 书架 / 全文库
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                
                .fillMaxSize()
        ) {
            AppTabPager(
                pageCount = 2,
                selectedTabIndex = selectedTab,
                onTabSelected = { selectedTab = it },
                modifier = Modifier.fillMaxSize(),
            ) { tabIndex ->
                Box(Modifier.fillMaxSize().padding(top = page.top)) {
                    when (tabIndex) {
                        0 -> Jiaocai1ShelfContent(vm, images, onOpenBook, onImportPdf)
                        else -> Jiaocai1BrowseContent(vm, images, active = selectedTab == tabIndex, onOpenBook = onOpenBook)
                    }
                }
            }
        }
        }
    }
}

/**
 * 「书架 + 全文库（检索/分类合一）」内容区，不带 Scaffold / TopAppBar，
 * 供 `:app` 的 `jiaocai.TextbookScreen` 对应栏调用（所以是 public）。
 */
@Composable
fun Jiaocai1ShelfContent(
    vm: Jiaocai1ViewModel,
    images: Jiaocai1PageImages,
    onOpenBook: (ssno: String, title: String) -> Unit,
    onImportPdf: (() -> Unit)? = null,
) {
    val shelf by vm.shelf.collectAsStateWithLifecycle()
    ShelfTab(
        items = shelf,
        // 取数失败的一句话（只有 serve 那一份会发；Android / 桌面恒 null）：
        // 空书架与「这一次没读到」在屏上必须是两件事，所以那一条走 ErrorState
        error = vm.shelfError,
        onRetry = { vm.reloadShelf() },
        images = images,
        onOpen = { onOpenBook(it.ssno, it.title) },
        onRemove = { ssno -> vm.removeFromShelf(ssno) },
        onImportPdf = onImportPdf,
    )
}

/**
 * 全文库栏：关键词为空、也没选分类时先看分类树（分类浏览往往比关键词更容易找到教材）；
 * 一旦有关键词或选了分类，就切到检索结果列表。不再是两个平行标签，是同一栏内的两种状态。
 */
@Composable
fun Jiaocai1BrowseContent(
    vm: Jiaocai1ViewModel,
    images: Jiaocai1PageImages,
    /** 这一栏正被选中。翻页器会提前组合相邻的栏，没切过来之前不发请求。 */
    active: Boolean,
    onOpenBook: (ssno: String, title: String) -> Unit,
) {
    // 检索框一直在顶上，下面才在「分类树」和「检索结果」之间切换。
    // 合并教材页（PR L）时写成了关键词为空就整栏换成分类树，检索框只长在结果页里：
    // 于是一进全文库根本没有地方输关键词，搜过以后把关键词删空，输入框还会连同整栏一起消失。
    // 分类树什么时候出现：没限定分类，并且关键词为空或者还没按下检索。
    val showBrowse = vm.cls.isBlank() && (vm.keyword.isBlank() || vm.result == null) &&
        !vm.loading && vm.error == null
    BelowTopBar {
        SearchTab(
            showBrowse = showBrowse,
            browse = {
                CategoryTab(
                    vm = vm,
                    active = active,
                    onPick = { vm.pickCategory(it) },
                )
            },
            keyword = vm.keyword,
            onKeywordChange = { vm.keyword = it },
            field = vm.field,
            onFieldChange = { vm.changeField(it) },
            clsName = vm.clsName,
            clsPath = vm.clsPath.map { it.name },
            onClearCls = { vm.clearCls() },
            onBrowseCls = { vm.browseClsLevel() },
            books = vm.books,
            result = vm.result,
            loading = vm.loading,
            moreFailed = vm.moreFailed,
            error = vm.error,
            images = images,
            onSearch = { vm.search(1) },
            onLoadMore = { vm.result?.let { if (it.hasMore) vm.search(it.currentPage + 1) } },
            onOpenBook = { onOpenBook(it.ssno, it.title) },
        )
    }
}

// ── 书架 ─────────────────────────────────────────────────────────────

@Composable
private fun ShelfTab(
    items: List<Jiaocai1ShelfRecord>,
    error: String?,
    onRetry: () -> Unit,
    images: Jiaocai1PageImages,
    onOpen: (Jiaocai1ShelfRecord) -> Unit,
    onRemove: suspend (String) -> Unit,
    onImportPdf: (() -> Unit)? = null,
) {
    val strings = JiaocaiStrings.current
    val common = CommonStrings.current
    val scope = rememberCoroutineScope()
    val listState = rememberRetainedLazyStaggeredGridState("jiaocai1_shelf")
    val uniqueItems = remember(items) { items.distinctBy { it.ssno } }
    // 移出书架会连阅读进度一起丢，先确认再删
    var pendingRemove by remember { mutableStateOf<Jiaocai1ShelfRecord?>(null) }

    pendingRemove?.let { target ->
        val targetTitle = target.title.ifBlank { strings.untitledTextbook }
        RoundDialog(
            show = true,
            title = strings.removeFromShelfTitle,
            summary = if (isLocalPdfSsno(target.ssno)) {
                strings.removeFromShelfSummaryLocal(targetTitle)
            } else {
                strings.removeFromShelfSummary(targetTitle)
            },
            onDismissRequest = { pendingRemove = null },
        ) {
            DialogButtons(
                strings.actionRemove,
                {
                    val ssno = target.ssno
                    pendingRemove = null
                    scope.launch { onRemove(ssno) }
                },
                cancel = common.cancel,
                onCancel = { pendingRemove = null },
            )
        }
    }

    // 「没读到」优先于「空」：serve 那一侧会话过期 / 网络故障时，书架里明明可能有好几本书
    if (error != null) {
        ErrorState(error, onRetry = onRetry, modifier = Modifier.fillMaxSize())
        return
    }

    if (uniqueItems.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                EmptyState(
                    title = strings.shelfEmptyTitle,
                    subtitle = if (onImportPdf != null) strings.shelfEmptySubtitleWithImport else "",
                    icon = Icons.AutoMirrored.Filled.LibraryBooks,
                )
                if (onImportPdf != null) {
                    Spacer(Modifier.height(12.dp))
                    PillButton(
                        text = strings.importLocalPdf,
                        onClick = onImportPdf,
                        primary = true,
                    )
                }
            }
        }
        return
    }

    // 宽屏书架分两三列（见 AdaptiveCardGrid）
    AdaptiveCardGrid(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        spacing = 10.dp,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        fullLineItem {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    strings.shelfBookCount(uniqueItems.size),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.weight(1f),
                )
                if (onImportPdf != null) {
                    PillButton(strings.importPdfShort, onImportPdf, small = true, tonal = true, primary = true, icon = Icons.Default.Add)
                }
            }
        }
        items(uniqueItems, key = { it.ssno }) { row ->
            ShelfCard(
                row = row,
                images = images,
                onOpen = { onOpen(row) },
                onRemove = { pendingRemove = row },
            )
        }
        fullLineItem { Spacer(Modifier.height(60.dp)) }
    }
}

@Composable
private fun ShelfCard(
    row: Jiaocai1ShelfRecord,
    images: Jiaocai1PageImages,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val language = AppLocale.current
    val strings = JiaocaiStrings.of(language)
    val progressFrac = if (row.totalPages > 0)
        ((row.lastReadIndex + 1f) / row.totalPages).coerceIn(0f, 1f)
    else 0f
    val progressLabel = if (row.totalPages > 0) {
        strings.pageProgressWithTotal(row.lastReadIndex + 1, row.totalPages)
    } else {
        strings.pageProgress(row.lastReadIndex + 1)
    }
    val whenLabel = relativeReadAt(row.lastReadAt, language)
    // 书封 → 阅读器的「一镜到底」，见 [COVER_CORNER]
    val cover = rememberZoomOrigin(COVER_CORNER)

    SolidCard(
        Modifier.fillMaxWidth(),
        onClick = { cover.open(AppRoute.Jiaocai1Reader(row.ssno, row.title)) { onOpen() } },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverThumb(
                url = row.coverUrl,
                images = images,
                title = row.title,
                ssno = row.ssno,
                refreshKey = row.lastReadAt,
                width = 64.dp,
                height = 88.dp,
                modifier = cover.modifier,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    row.title.ifBlank { strings.untitledTextbook },
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (row.author.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        row.author,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (row.totalPages > 0) {
                    ProgressLine(progressFrac, height = 3.dp)
                    Spacer(Modifier.height(6.dp))
                }
                Text(
                    listOf(progressLabel, whenLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            // 48dp 触摸目标：紧挨着整卡点击区，小了极易误触进阅读器
            AppIconButton(onRemove, Modifier.size(48.dp), danger = true) {
                Icon(Icons.Outlined.Delete, contentDescription = strings.removeFromShelfTitle, modifier = Modifier.size(20.dp))
            }
        }
    }
}

private fun relativeReadAt(at: Long, language: ResolvedLanguage): String {
    if (at <= 0L) return ""
    val min = (Clock.System.now().toEpochMilliseconds() - at) / 60_000L
    return if (min < 60 * 24 * 7) {
        L10nFormat.relativeMinutesAgo(min, language)
    } else {
        L10nFormat.monthDay(campusDateTimeOf(at).date, language)
    }
}

// ── 检索页 ───────────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchTab(
    /** true 时检索框下面放 [browse]（分类树），不放检索结果。见 Jiaocai1BrowseContent。 */
    showBrowse: Boolean,
    browse: @Composable () -> Unit,
    keyword: String,
    onKeywordChange: (String) -> Unit,
    field: Jiaocai1SearchField,
    onFieldChange: (Jiaocai1SearchField) -> Unit,
    clsName: String,
    /** 限定分类的整条链路（大类 → 选中的那一类）；空 = 只知道名字。 */
    clsPath: List<String> = emptyList(),
    onClearCls: () -> Unit,
    /** 点链路：回到分类树里那一层。 */
    onBrowseCls: () -> Unit = onClearCls,
    books: List<Jiaocai1Book>,
    result: Jiaocai1SearchResult?,
    loading: Boolean,
    moreFailed: Boolean,
    error: String?,
    images: Jiaocai1PageImages,
    onSearch: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenBook: (Jiaocai1Book) -> Unit,
) {
    val strings = JiaocaiStrings.current
    val listState = rememberRetainedLazyStaggeredGridState("jiaocai1_search_${field.key}_$clsName")
    val uniqueBooks = remember(books) { books.distinctBy { it.ssno } }
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.readableWidth().fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
            SearchField(keyword, onKeywordChange, Modifier.fillMaxWidth(), label = strings.searchByFieldHint(field.localizedLabel(strings)), onSearch = { onSearch() })
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                var choosing by remember { mutableStateOf(false) }
                Box {
                    AppFilterChip(choosing, { choosing = true }, strings.filterByField(field.localizedLabel(strings)), opensMenu = true)
                    AppDropdownMenu(choosing, { choosing = false }) { Jiaocai1SearchField.entries.forEach { one -> option(one.localizedLabel(strings), selected = one == field) { onFieldChange(one) } } }
                }
                if (clsName.isNotBlank()) {
                    // 整条链路，太长时中间折成「…」
                    val chain = clsPath.ifEmpty { listOf(clsName) }
                    val parts = if (chain.size > 3) listOf(chain.first(), "…", chain.last()) else chain
                    val backToLevelLabel = strings.backToCategoryLevel
                    // 点叉取消限定；点文字回到分类树那一层
                    ClosableChip(
                        parts.joinToString(" › "), onClose = onClearCls, modifier = Modifier.semantics { onClick(backToLevelLabel, null) },
                        closeLabel = strings.clearCategoryFilter, onClick = onBrowseCls,
                    )
                }
            }
        }

        when {
            showBrowse -> Box(Modifier.weight(1f).fillMaxSize()) { browse() }
            loading -> LoadingState(strings.searching, modifier = Modifier.weight(1f).fillMaxSize())
            error != null -> ErrorState(error, onRetry = onSearch, modifier = Modifier.weight(1f).fillMaxSize())
            result == null -> EmptyState(
                title = strings.libraryEmptyIdleTitle,
                subtitle = strings.libraryEmptyIdleSubtitle,
                icon = Icons.AutoMirrored.Filled.LibraryBooks,
                modifier = Modifier.weight(1f).fillMaxSize(),
            )
            books.isEmpty() -> EmptyState(
                title = strings.libraryNoResultsTitle,
                subtitle = strings.libraryNoResultsSubtitle,
                icon = Icons.AutoMirrored.Filled.MenuBook,
                modifier = Modifier.weight(1f).fillMaxSize(),
            )
            // 宽屏检索结果分两三列（见 AdaptiveCardGrid）
            else -> AdaptiveCardGrid(
                state = listState,
                modifier = Modifier.weight(1f),
                spacing = 10.dp,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            ) {
                fullLineItem {
                    Text(
                        strings.searchResultTotal(result.totalRows),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                }
                items(uniqueBooks, key = { it.ssno }) { book ->
                    Jiaocai1BookCard(book = book, images = images, onClick = { onOpenBook(book) })
                }
                if (result.hasMore) {
                    fullLineItem {
                        if (moreFailed) {
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) { io.github.dzhz.ui.controls.TextLink(text = strings.loadMoreFailedRetry, onClick = onLoadMore) }
                        } else {
                            LaunchedEffect(result.currentPage) { onLoadMore() }
                            Box(
                                Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                contentAlignment = Alignment.Center
                            ) { LoadingArc(size = 24.dp) }
                        }
                    }
                }
                fullLineItem { Spacer(Modifier.height(60.dp)) }
            }
        }
    }
}

@Composable
private fun Jiaocai1BookCard(
    book: Jiaocai1Book,
    images: Jiaocai1PageImages,
    onClick: () -> Unit,
) {
    // 检索结果点开同样从书封长成阅读器（与书架同一套，见 [COVER_CORNER]）
    val cover = rememberZoomOrigin(COVER_CORNER)
    SolidCard(
        Modifier.fillMaxWidth(),
        onClick = { cover.open(AppRoute.Jiaocai1Reader(book.ssno, book.title)) { onClick() } },
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top) {
            CoverThumb(
                url = book.coverUrl,
                images = images,
                title = book.title,
                width = 56.dp,
                height = 76.dp,
                modifier = cover.modifier,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    book.title, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                val meta = listOf(book.author, book.publishDate).filter { it.isNotBlank() }
                if (meta.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        meta.joinToString(" · "),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                if (book.callNo.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        JiaocaiStrings.current.callNumber(book.callNo),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                }
            }
        }
    }
}

@Composable
private fun CoverThumb(
    url: String,
    images: Jiaocai1PageImages,
    title: String = "",
    width: Dp = 56.dp,
    height: Dp = 76.dp,
    /** 无封面地址时用缓存首页 */
    ssno: String? = null,
    /** 变化时重取缩略图 */
    refreshKey: Any? = null,
    /** 挂在封面最外层（放大转场的起点，见 [COVER_CORNER]）。 */
    modifier: Modifier = Modifier,
) {
    var bitmap by remember(url, ssno) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(url, ssno, refreshKey) {
        bitmap = images.loadCover(url, 200) ?: ssno?.let { images.loadFirstPage(it, 200) }
    }
    val bmp = bitmap
    val strings = JiaocaiStrings.current
    BookCover(
        title.ifBlank { strings.untitledTextbook },
        modifier.width(width).height(height),
        state = if (bmp != null) PictureState.Ready else PictureState.Failed,
        corner = COVER_CORNER,
        picture = bmp?.let { picture ->
            {
                Image(
                    bitmap = picture,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
        },
    )
}

/**
 * 书封圆角，也是书封 → 阅读器放大转场起点的圆角。
 *
 * 阅读器是独立路由（`AppRoute.Jiaocai1Reader`，`:app` 里注册成 `expand(...)` 转场），miuix-nav 不支持跨页
 * 共享元素，所以「一镜到底」走 [io.github.dzhz.ui.nav.ExpandOrigins]：点开那一刻登记这张封面的位置，
 * 阅读器从封面长到全屏，返回再缩回封面（书架按最近阅读重排后，缩回的是它此刻所在的位置）。
 * 登记用的路由 id 必须与宿主 `onOpenBook` 压栈的那条一字不差（ssno + title 都参与 id）。
 * 桌面 / Web 不走 ExpandOrigins 的压栈钩子，登记了也不生效，照常打开。
 */
private val COVER_CORNER = 8.dp

private fun coverInitial(title: String, fallback: String): String {
    val ch = title.firstOrNull { !it.isWhitespace() } ?: return fallback
    return ch.uppercaseChar().toString()
}

// ── 分类浏览页 ───────────────────────────────────────────────────────

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CategoryTab(
    vm: Jiaocai1ViewModel,
    active: Boolean,
    onPick: (Jiaocai1Category) -> Unit,
) {
    val strings = JiaocaiStrings.current
    // 上次失败的留给用户点重试：每次切过来都自动重来，会反复登录学校
    LaunchedEffect(vm, active) { if (active && vm.categoryErrorText == null) vm.loadCategories() }
    BackHandler(enabled = vm.categoryPath.isNotEmpty()) {
        vm.categoryPath = vm.categoryPath.dropLast(1)
    }

    Column(Modifier.fillMaxSize()) {
        when {
            vm.categoryError != null -> ErrorState(
                vm.categoryError!!,
                onRetry = { vm.reloadCategories() },
                modifier = Modifier.weight(1f).fillMaxSize(),
            )
            vm.categoryRoots.isEmpty() -> LoadingState(strings.loadingCategories, modifier = Modifier.weight(1f).fillMaxSize())
            else -> {
                // 路径胶囊钉在上面不跟着滑；下面每一层是一页，点进去标准推入、退回反过来
                if (vm.categoryPath.isNotEmpty()) io.github.dzhz.ui.surface.PathCapsule(
                    segments = listOf(strings.allCategories) + vm.categoryPath.map { it.name },
                    onJump = { i -> vm.categoryPath = vm.categoryPath.take(i) },
                    modifier = Modifier.readableWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                )
                io.github.dzhz.ui.motion.AppDrillContent(
                    targetState = vm.categoryPath,
                    depthOf = { it.size },
                    contentKey = { path -> path.joinToString("/") { it.id } },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    label = "jiaocai1Category",
                ) { path ->
                    CategoryLevel(
                        path = path,
                        roots = vm.categoryRoots,
                        onPick = onPick,
                        onOpen = { node -> vm.categoryPath = path + node },
                    )
                }
            }
        }
    }
}

/** 分类树的一层：「查看本类图书」+ 这一层的子类。 */
@Composable
private fun CategoryLevel(
    path: List<Jiaocai1Category>,
    roots: List<Jiaocai1Category>,
    onPick: (Jiaocai1Category) -> Unit,
    onOpen: (Jiaocai1Category) -> Unit,
) {
    val here = path.lastOrNull()
    val current = here?.children ?: roots
    val listState = rememberRetainedLazyListState("jiaocai1_cat_" + path.joinToString("/") { it.id })
    PageList(
        modifier = Modifier.readableWidth(),
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        item {
            SolidCard(Modifier.fillMaxWidth()) {
                Column {
                    if (here != null) {
                        CategoryBrowseAllRow(node = here, onClick = { onPick(here) })
                    }
                    current.forEach { node ->
                        CategoryRow(
                            node = node,
                            onClick = { if (node.children.isEmpty()) onPick(node) else onOpen(node) },
                        )
                    }
                }
            }
        }
        item { Spacer(Modifier.height(60.dp)) }
    }
}

@Composable
private fun CategoryBrowseAllRow(
    node: Jiaocai1Category,
    onClick: () -> Unit,
) {
    val strings = JiaocaiStrings.current
    CompositionLocalProvider(LocalContentColor provides DzhzTheme.colors.accent) {
        ListRow(
            strings.browseCategoryBooks,
            note = node.name,
            noteLines = 1,
            leading = { CategoryMark(label = strings.coverFallbackInitial, tinted = true) },
            chevron = true,
            onClick = onClick,
        )
    }
}

@Composable
private fun CategoryRow(
    node: Jiaocai1Category,
    onClick: () -> Unit,
) {
    val strings = JiaocaiStrings.current
    val hasChildren = node.children.isNotEmpty()
    ListRow(
        node.name,
        note = if (hasChildren) strings.subcategoryCount(node.children.size) else "",
        leading = { CategoryMark(label = node.name) },
        chevron = hasChildren,
        onClick = onClick,
    )
}

@Composable
private fun CategoryMark(label: String, tinted: Boolean = false) {
    val strings = JiaocaiStrings.current
    val ch = coverInitial(label, strings.coverFallbackInitial)
    val fg = if (tinted) DzhzTheme.colors.accent else Brights.of(label)
    IconTile(fg, size = 36.dp) {
        Text(
            ch,
            style = DzhzTheme.type.small.strong,
            fontWeight = FontWeight.SemiBold,
            color = fg,
        )
    }
}

private fun Jiaocai1SearchField.localizedLabel(strings: JiaocaiStringsTable): String = when (this) {
    Jiaocai1SearchField.BOOK_NAME -> strings.searchFieldBookName
    Jiaocai1SearchField.AUTHOR -> strings.searchFieldAuthor
    Jiaocai1SearchField.THEME -> strings.searchFieldTheme
    Jiaocai1SearchField.CALL_NO -> strings.searchFieldCallNo
    Jiaocai1SearchField.ISBN -> strings.searchFieldIsbn
}
