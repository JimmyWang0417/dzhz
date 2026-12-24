package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.xjtu.toolbox.ui.glass.couiSource
import com.xjtu.toolbox.ui.glass.coui.ChipTabRow
import com.xjtu.toolbox.ui.glass.coui.CouiChipTabItem
import com.xjtu.toolbox.ui.glass.coui.LocalCouiToolbarBackdrop
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.couiEffectsSupported
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/**
 * 一排单选分类胶囊，整行横向滚动、自带左右 16dp 和上下 8dp 留白。
 * 是 COUI `ChipTabRow`（玻璃材质、选中过渡、点到的项自动滚进视野）；画不了玻璃的设备、开着主题时用 [AppFilterChip]。
 */
@Composable
fun <K : Any> AppChipTabRow(
    options: List<K>,
    selected: K,
    onSelect: (K) -> Unit,
    label: (K) -> String,
    modifier: Modifier = Modifier,
    /** 胶囊底下的颜色（玻璃材质采它）。默认页面底色（有壁纸时透明，露出全局背景，#847）；放在卡片里传卡片色。 */
    containerColor: Color = Color.Unspecified,
    /** 所在容器的左右内边距：整行伸到容器边缘，滚动渐隐落在边缘上。 */
    bleed: Dp = 0.dp,
    /** 重复点已选中项是否也回调 [onSelect]（学辅排序靠它翻升 / 降序）。 */
    reselectable: Boolean = false,
) {
    if (options.isEmpty()) return
    // pageBackgroundColor 是 @Composable getter，先在组合里取出来再走 takeOrElse
    val fallback = pageBackgroundColor
    GlassChipTabRow(
        options = options,
        // 选中项不在列表里（数据刷新的间隙）时落到第一项
        selected = if (selected in options) selected else options.first(),
        onSelect = onSelect,
        label = label,
        containerColor = containerColor.takeOrElse { fallback },
        modifier = modifier.fillMaxWidth().bleedHorizontal(bleed),
        reselectable = reselectable,
        multi = null,
    )
}

/** [AppChipTabRow] 的多选版：落在 [selected] 里的都高亮，点一项回调 [onToggle]，增删由宿主决定。 */
@Composable
fun <K : Any> AppMultiChipTabRow(
    options: List<K>,
    selected: Set<K>,
    onToggle: (K) -> Unit,
    label: (K) -> String,
    modifier: Modifier = Modifier,
    containerColor: Color = Color.Unspecified,
    bleed: Dp = 0.dp,
) {
    if (options.isEmpty()) return
    val fallback = pageBackgroundColor
    GlassChipTabRow(
        options = options,
        selected = options.first(),
        onSelect = onToggle,
        label = label,
        containerColor = containerColor.takeOrElse { fallback },
        modifier = modifier.fillMaxWidth().bleedHorizontal(bleed),
        reselectable = true,
        multi = selected,
    )
}

private fun Modifier.bleedHorizontal(by: Dp): Modifier = if (by == 0.dp) this else layout { measurable, constraints ->
    val extra = by.roundToPx()
    val width = constraints.maxWidth + extra * 2
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra, 0) }
}

/** [multi] 非 null 即多选，[selected] 不再参与。 */
@Composable
private fun <K : Any> GlassChipTabRow(
    options: List<K>,
    selected: K,
    onSelect: (K) -> Unit,
    label: (K) -> String,
    containerColor: Color,
    modifier: Modifier,
    reselectable: Boolean,
    multi: Set<K>?,
) {
    // 有主题时选中的那颗是实色，玻璃材质染不成深色块，换普通胶囊
    if (!couiEffectsSupported || LocalSkinTone.current != null) return FilterChipRow(options, selected, onSelect, label, modifier, multi)
    val labels = options.map(label)
    val items = remember(options, labels) { options.zip(labels) { key, text -> CouiChipTabItem(key, text) } }
    // 顶栏里采顶栏那层模糊；页面里自己垫一条底色——不采整页，页面采样源里也录着这排胶囊自己。
    // 有壁纸时底色是透明的（#847，不再挡住全局背景），玻璃要盖住的底由壁纸采样源当父源垫进来，
    // 不然透明的采样层盖不住底下的正文，字会清清楚楚透上来。
    // 这条底色只录不画（sampleOnly）：它和后面的页面同色，画上屏只会盖掉上方兄弟（如学辅的搜索框）
    // 伸进这一行的投影，在胶囊行上沿切出一条硬线
    val toolbar = LocalCouiToolbarBackdrop.current
    val wallpaper = LocalWallpaperBackdrop.current
    val own = if (toolbar == null) rememberCouiBackdrop(parent = wallpaper.couiSource(), sampleOnly = true) else null
    // 排在后面的兄弟（列表里紧跟的卡片）会盖住选中胶囊向下伸出的投影，在卡片上沿切出硬线：
    // 抬一层，让这一行画在同一父布局的兄弟之上（LazyColumn 的 item 也是兄弟）。只改绘制顺序，没有额外开销
    Box(modifier.zIndex(1f)) {
        if (own != null) Box(Modifier.matchParentSize().couiBackdrop(own).background(containerColor))
        ChipTabRow(
            modifier = Modifier.fillMaxWidth(),
            items = items,
            selectedKey = selected,
            onSelectedKeyChange = { key -> options.firstOrNull { it == key }?.let(onSelect) },
            backdrop = toolbar ?: own!!,
            dark = LocalIsDarkTheme.current,
            reselectable = reselectable,
            selectedKeys = multi,
        )
    }
}

/** 普通胶囊的同款排布。 */
@Composable
private fun <K : Any> FilterChipRow(
    options: List<K>,
    selected: K,
    onSelect: (K) -> Unit,
    label: (K) -> String,
    modifier: Modifier,
    multi: Set<K>?,
) {
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        options.forEach { option ->
            AppFilterChip(selected = multi?.contains(option) ?: (option == selected), onClick = { onSelect(option) }, label = label(option))
        }
    }
}
