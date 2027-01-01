package com.xjtu.toolbox.jiaocai

import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.BookCover
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.page.ownsHorizontalDrag
import io.github.dzhz.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.ui.components.BelowTopBar
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.lists.rememberRetainedLazyStaggeredGridState
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.adaptive.readableWidth
import androidx.compose.foundation.lazy.staggeredgrid.items
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.feedback.overScrollVertical

/**
 * 「查教材」栏内容，不带 Scaffold / TopAppBar：检索框 + 教材中心检索结果，
 * 搜索框为空时额外插一段「本学期我的教材」（只列出来，不再一键对应到全文库）。
 * 供 [TextbookScreen] 调用。
 */
@Composable
internal fun JiaocaiSearchContent(
    source: JiaocaiSource,
    termTextbooks: JiaocaiTermTextbooks,
    /** 全文库那一半的取数：教材详情里「阅读全文」要它（为 null 时那个按钮不画）。 */
    jiaocai1: Jiaocai1Source?,
    vm: JiaocaiViewModel,
    onOpenFullText: (ssno: String, title: String) -> Unit,
    modifier: Modifier = Modifier,
) = BelowTopBar {
    val strings = JiaocaiStrings.current
    val listState = rememberRetainedLazyStaggeredGridState("jiaocai_search")
    val keyword = vm.keyword
    val books = vm.books
    val isLoading = vm.loading
    val errorMsg = vm.error
    val hasSearched = vm.hasSearched
    val selected = vm.selected

    BackHandler(enabled = selected != null) { vm.selected = null }

    // 在网格外读：网格项滚出屏幕会被销毁，放里面每次滚回都重读一遍。null = 还没读完。
    var myTextbooks by remember { mutableStateOf<List<JiaocaiTermTextbook>?>(null) }
    LaunchedEffect(termTextbooks) { myTextbooks = termTextbooks.currentTerm() }

    // 搜索结果与教材区共用一个列表，二者切换时回到顶部
    var shownSearched by remember { mutableStateOf(hasSearched) }
    LaunchedEffect(hasSearched) {
        if (hasSearched != shownSearched) {
            shownSearched = hasSearched
            listState.scrollToItem(0)
        }
    }

    Column(
        modifier
            .fillMaxSize()
            // 有壁纸时透明（同 #852 的「局部底色挡壁纸」）
            .background(io.github.dzhz.ui.background.pageBackgroundColor)
    ) {
        SearchField(
            query = keyword,
            onQueryChange = { vm.keyword = it },
            label = strings.searchHint,
            onSearch = { vm.search() },
            // 宽屏限宽居中：一条搜索框横跨整个平板宽度不好用
            modifier = Modifier
                .readableWidth()
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )

        if (!hasSearched && !isLoading) {
            Column(Modifier.readableWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(strings.searchSuggestions, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().ownsHorizontalDrag().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        strings.suggestionAdvMath to "高等数学", // l10n-ignore
                        strings.suggestionCollegePhysics to "大学物理", // l10n-ignore
                        strings.suggestionProgramming to "程序设计", // l10n-ignore
                    ).forEach { (label, query) ->
                        PillButton(
                            text = label,
                            onClick = { vm.searchWith(query) },
                            small = true,
                        )
                    }
                }
            }
        }

        AnimatedContent(
                targetState = Triple(isLoading, errorMsg, books),
                contentKey = { (l, e, b) -> "$l|${e != null}|${b.size}" },
                transitionSpec = {
                    fadeIn(tween(240)) togetherWith fadeOut(tween(240))
                },
                label = "jiaocaiResult",
                modifier = Modifier.weight(1f),
            ) { (isLoading, errorMsg, books) ->
                when {
                    isLoading -> io.github.dzhz.ui.feedback.LoadingState(message = null)
                    errorMsg != null -> ErrorState(errorMsg, onRetry = { vm.search() })
                    hasSearched && books.isEmpty() ->
                        EmptyState(strings.catalogEmptyTitle, strings.catalogEmptySubtitle, Icons.Default.MenuBook)
                    // 宽屏教材卡分两三列（见 AdaptiveCardGrid）
                    else -> AdaptiveCardGrid(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        spacing = 10.dp,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        // 放进可滚动网格，避免教材多时末卡被压扁（#205）
                        if (!hasSearched) {
                            fullLineItem {
                                MyTextbooksSection(textbooks = myTextbooks)
                            }
                        } else {
                            fullLineItem {
                                Text(
                                    strings.catalogResultCount(books.size),
                                    style = DzhzTheme.type.note, color = DzhzTheme.colors.muted,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp)
                                )
                            }
                        }
                        items(books) { book ->
                            BookCard(book = book, onClick = { vm.selected = book })
                        }
                        fullLineItem { Spacer(Modifier.height(80.dp)) }
                    }
                }
            }

        selected?.let { book ->
            JiaocaiBookSheet(
                source = source,
                book = book,
                onDismiss = { vm.selected = null },
                // 没有全文库那一半（本端没有那条链）时 `onRead = null`：详情卡里那个
                // 「阅读全文」按钮整个不画（见 `JiaocaiBookSheet` 的说明）。
                onRead = if (jiaocai1 != null) { ssno -> onOpenFullText(ssno, book.title) } else null,
            )
        }
    }
}

@Composable
private fun BookCard(book: JiaocaiBook, onClick: () -> Unit) {
    SolidCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.Top) {
            BookCover(book.title, Modifier.width(56.dp).height(76.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    book.title,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                if (book.author.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        book.author,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (book.summary.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        book.summary,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (book.hasFullText) {
                    Spacer(Modifier.height(6.dp))
                    Tag(JiaocaiStrings.current.tagFullTextAvailable)
                }
            }
        }
    }
}

@Composable
private fun JiaocaiBookSheet(
    source: JiaocaiSource,
    book: JiaocaiBook,
    onDismiss: () -> Unit,
    /** 开了全文阅读才传（本端没有 `jiaocai1` 那条链时传 null ⇒ 那个按钮不画）。 */
    onRead: ((ssno: String) -> Unit)?,
) {
    var ssno by remember(book.id) { mutableStateOf(book.ssno) }
    var resolving by remember(book.id) { mutableStateOf(false) }
    LaunchedEffect(book.id) {
        // 没有阅读入口时连 `ssno` 也不拉：拉了也没地方用（入口那半在下面同一个判断里）
        if (onRead == null) return@LaunchedEffect
        if (ssno != null || !book.hasFullText) return@LaunchedEffect
        resolving = true
        ssno = source.fetchSsno(book)
        resolving = false
    }

    RoundSheet(
        halfFirst = false,
        show = true,
        title = book.title,
        onDismissRequest = onDismiss,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .overScrollVertical()
                .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
        ) {
            if (book.author.isNotBlank()) {
                Text(
                    book.author,
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted
                )
                Spacer(Modifier.height(12.dp))
            }

            val infoFields = book.fields.filterKeys { it !in HIDDEN_FIELDS }
            if (infoFields.isNotEmpty()) {
                infoFields.forEach { (key, value) ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                        Text(
                            key,
                            style = DzhzTheme.type.small,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.width(88.dp)
                        )
                        Text(value, style = DzhzTheme.type.small, modifier = Modifier.weight(1f))
                    }
                }
            } else if (book.summary.isNotBlank()) {
                Text(
                    book.summary,
                    style = DzhzTheme.type.small,
                    color = DzhzTheme.colors.muted
                )
            }

            // 见参数说明：本端没有全文阅读（serve 形态）时连这个按钮都不画 ——
            // 画一个点了打不开的「阅读全文」比不画更差。
            val strings = JiaocaiStrings.current
            val reader = onRead
            if (book.hasFullText && reader != null) {
                Spacer(Modifier.height(16.dp))
                val ready = ssno
                if (ready == null && !resolving) NoticeBar(strings.bookNotReadableOnline)
                else PillButton(
                    strings.actionReadFullText, { ready?.let(reader) }, Modifier.fillMaxWidth(), primary = true,
                    phase = if (ready == null) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.resolvingFullTextUrl,
                )
            }
        }
    }
}

/** 获取方式相关字段已由「阅读全文」承担，不再列出 */
private val HIDDEN_FIELDS = setOf("获取方式一", "获取方式二", "获取方式一地址", "获取方式二地址") // l10n-ignore

// ── 本学期我的教材 ───────────────────────────────────────────────────
//
// 三种「教材」不是一回事，别当成重复功能：
// - 这里的「课程选用教材」答的是「我这学期的课用什么书」，数据来自教务、
//   已经缓存在 schedule_textbooks_$term，跟下面的教材中心检索无关；
// - 「查教材」栏主体（上面 AnimatedContent 那部分）答的是「某门课配什么书（全校范围）」，
//   来自 JiaocaiApi.search（现在屏只认 JiaocaiSource 端口）；
// - 「全文库」栏答的是「读书」，来自 Jiaocai1Api（现在屏只认 Jiaocai1Source 端口），全文库只认 IP、不走 CAS，校外大概率用不了。
// 这里只列出「我这学期的教材」：原先那个一键「读全文」（按 ISBN / 书名去全文库对应）对不准，已删掉，
// 要读全文请到「全文库」栏自己检索。

@Composable
private fun MyTextbooksSection(
    /** null = 还没读完缓存，先不画，免得闪一下空态。 */
    textbooks: List<JiaocaiTermTextbook>?,
) {
    val list = textbooks ?: return
    val strings = JiaocaiStrings.current
    if (list.isEmpty()) {
        SolidCard(Modifier.readableWidth().padding(vertical = 6.dp).fillMaxWidth()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(strings.myTermTextbooksEmptyTitle, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
                EmptyState(strings.myTermTextbooksEmptyMessage, compact = true)
            }
        }
        return
    }

    Column(Modifier.readableWidth().padding(vertical = 6.dp)) {
        Text(strings.myTermTextbooksTitle, Modifier.padding(start = 4.dp), style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            list.forEach { item ->
                MyTextbookRow(item = item)
            }
        }
    }
}

@Composable
private fun MyTextbookRow(item: JiaocaiTermTextbook) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Text(
                item.courseName,
                style = DzhzTheme.type.small,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                listOf(item.textbookName, item.author, item.publisher)
                    .filter { it.isNotBlank() }
                    .joinToString(" · "),
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
