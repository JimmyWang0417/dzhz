package com.xjtu.toolbox.yellowpage

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.rememberPageGlass
import com.xjtu.toolbox.util.searchRanked
import io.github.dzhz.ui.glass.PageScaffold

import io.github.dzhz.ui.feedback.DropRefresh
import com.xjtu.toolbox.util.withXianAreaCode
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import io.github.dzhz.ui.motion.enterOnce
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.github.dzhz.ui.controls.LetterIndex
import io.github.dzhz.ui.input.copyOnLongPress
import io.github.xjtudzhz.pinyin.Pinyin
import com.xjtu.toolbox.platform.rememberCopyText
import com.xjtu.toolbox.platform.rememberPhoneDialer
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlinx.coroutines.launch
import io.github.dzhz.ui.background.pageMutedColor

/** 校园黄页。 */
@Composable
fun YellowPageScreen(
    api: YellowPageSource,
    onBack: () -> Unit,
    errorText: (Throwable) -> String,
) {
    val dial = rememberPhoneDialer()
    val scope = rememberCoroutineScope()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val strings = CampusStrings.current

    var data by remember { mutableStateOf<YellowPageData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var refreshing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableIntStateOf(0) }

    suspend fun load(force: Boolean = false) {
        if (force) refreshing = true else loading = true
        error = null
        try {
            // 取数已是 Ktor 的挂起调用，自己处理 IO；不再需要 withContext(Dispatchers.IO)
            data = api.getData(force)
            if (selectedCategory == 0) {
                selectedCategory = data?.categories?.firstOrNull()?.id ?: 0
            }
        } catch (e: Exception) {
            error = errorText(e)
        } finally {
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(Unit) { load() }

    val shown = remember(data, query, selectedCategory) {
        val all = data?.departments.orEmpty()
        if (query.isNotBlank()) {
            all.searchRanked(query) { listOf(it.name, it.phone) }
        } else {
            all.filter { it.categoryId == selectedCategory }
                .sortedWith(departmentOrder)
        }
    }
    val initials = remember(shown, query) {
        if (query.isNotBlank() || shown.size < 10) emptyList()
        else shown.map { departmentInitial(it.name) }
    }
    val letterStarts = remember(initials) {
        buildMap<String, Int> {
            initials.forEachIndexed { index, letter -> if (letter !in this) put(letter, index) }
        }
    }
    val gridState = rememberLazyStaggeredGridState()
    val categories = data?.categories.orEmpty()
    val showCategories = query.isBlank() && categories.isNotEmpty()
    val headerCount = if (showCategories) 3 else 2
    val currentLetter by remember(initials, headerCount) {
        derivedStateOf {
            if (initials.isEmpty()) null
            else {
                val idx = (gridState.firstVisibleItemIndex - headerCount).coerceIn(0, initials.lastIndex)
                initials[idx]
            }
        }
    }
    val showLetterIndex = letterStarts.size >= 3

    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    val glass = rememberPageGlass()
    PageScaffold(
        title = strings.yellowpageTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        DropRefresh(
            refreshing = refreshing,
            onRefresh = { scope.launch { load(force = true) } },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
        when {
            loading -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) { io.github.dzhz.ui.motion.SkeletonList(Modifier.fillMaxSize(), rows = 8, rowHeight = 64.dp) }
            error != null && data == null -> FullPageState(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = page.top)) {
                ErrorState(
                    strings.yellowpageLoadError(error.orEmpty()),
                    onRetry = { scope.launch { load(force = true) } },
                    modifier = Modifier.fillMaxSize()
                )
            }
            // 宽屏机构卡分两三列（见 AdaptiveCardGrid）。卡片自带左右 16dp 外边距，列间距给 0。
            else -> Box(Modifier.fillMaxSize()) {
                io.github.dzhz.ui.adaptive.AdaptiveCardGrid(
                    modifier = Modifier.fillMaxSize(),
                    state = gridState,
                    contentPadding = PaddingValues(top = page.top, bottom = 24.dp, end = if (showLetterIndex) 18.dp else 0.dp),
                    spacing = 10.dp,
                    horizontalSpacing = 0.dp,
                ) {
                    fullLineItem {
                        io.github.dzhz.ui.fields.SearchField(
                            query = query,
                            onQueryChange = { query = it },
                            label = strings.yellowpageSearchLabel(data?.departments?.size ?: 0),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .padding(top = 8.dp)
                        )
                    }
                    if (showCategories) {
                        fullLineItem {
                            io.github.dzhz.ui.controls.AppChipTabRow(
                                options = categories.map { it.id },
                                selected = selectedCategory,
                                onSelect = { selectedCategory = it },
                                label = { id -> categories.firstOrNull { it.id == id }?.name.orEmpty() },
                            )
                        }
                    }
                    // 分类名胶囊上已经有了，这里只给数量和更新时间
                    fullLineItem {
                        Text(
                            (if (query.isBlank()) "" else strings.yellowpageSearchPrefix) + strings.yellowpageCount(shown.size) +
                                data?.updateTime?.takeIf { it.isNotBlank() }?.let { strings.yellowpageUpdatedAt(it) }.orEmpty(),
                            style = DzhzTheme.type.note,
                            color = pageMutedColor,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                    }
                    if (shown.isEmpty()) {
                        fullLineItem {
                            EmptyState(
                                title = strings.yellowpageEmptyTitle,
                                subtitle = strings.yellowpageEmptySubtitle,
                                modifier = Modifier.fillMaxWidth().padding(top = 36.dp)
                            )
                        }
                    } else {
                        itemsIndexed(shown, key = { _, it -> it.id }) { _, department ->
                            DepartmentCard(
                                // 换分类：留下的挪位，新出现的淡入
                                modifier = Modifier
                                    .animateItem()
                                    .enterOnce(),
                                department = department,
                                onDial = { number -> dial(number) }
                            )
                        }
                    }
                }
                if (showLetterIndex) {
                    LetterIndex(
                        available = letterStarts.keys,
                        current = currentLetter,
                        onSelect = { letter ->
                            val target = letterStarts[letter] ?: return@LetterIndex
                            scope.launch { gridState.scrollToItem(headerCount + target) }
                        },
                        modifier = Modifier
                            .align(Alignment.CenterEnd)
                            .padding(top = page.top + 8.dp, bottom = 24.dp),
                    )
                }
            }
        }
        }
    }
}

internal val departmentOrder = compareBy<YellowPageDepartment>(
    { departmentInitial(it.name) == "#" }, { departmentInitial(it.name) }, { it.name },
)

internal fun departmentInitial(name: String): String {
    val first = name.trim().firstOrNull() ?: return "#"
    if (first in 'a'..'z' || first in 'A'..'Z') return first.uppercaseChar().toString()
    val letter = Pinyin.readingsOf(first).firstOrNull()?.firstOrNull()
    return if (letter != null && letter in 'a'..'z') letter.uppercaseChar().toString() else "#"
}

/** 一个机构：名字一行，号码排成一行可点的胶囊（点了拨号、长按复制）。 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun DepartmentCard(
    department: YellowPageDepartment,
    onDial: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val copy = rememberCopyText()
    val primary = DzhzTheme.colors.accent
    SolidCard(modifier.fillMaxWidth().padding(horizontal = 16.dp), padding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)) {
        Text(
            department.name,
            style = DzhzTheme.type.body,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(10.dp))
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            department.phoneItems.forEach { raw ->
                val item = raw.withXianAreaCode()
                val number = department.dialNumber(raw)
                if (number.isBlank()) Tag(item, Modifier.copyOnLongPress(item, copy))
                else PillButton(item, { onDial(number) }, small = true, tonal = true, icon = Icons.Default.Call, onLongClick = { copy(item) })
            }
        }
    }
}
