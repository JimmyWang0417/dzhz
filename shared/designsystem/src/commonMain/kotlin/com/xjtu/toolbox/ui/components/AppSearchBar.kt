package com.xjtu.toolbox.ui.components

import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.skin.drawSkinArt
import com.xjtu.toolbox.ui.skin.LocalSkinTone
import com.xjtu.toolbox.ui.skin.AppSkins
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.InputField
import top.yukonga.miuix.kmp.basic.SearchBar

/**
 * 简化版 MIUIX SearchBar — 仅作为搜索框样式使用，不展开搜索结果页。
 * 统一替换原项目内分散的 TextField + leadingIcon 自制搜索栏。
 */
@Composable
fun AppSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    label: String = "搜索",
    modifier: Modifier = Modifier,
    onSearch: (String) -> Unit = {}
) {
    val tone = LocalSkinTone.current
    val perch = AppSkins.current?.perch
    var focused by remember { mutableStateOf(false) }
    // 平时干净，点进去描边亮起、小装饰从上沿冒出来；画在框外，不占位置
    val rise by animateFloatAsState(if (focused && tone != null) 1f else 0f, spring(dampingRatio = 0.62f, stiffness = 520f), label = "searchPerch")
    SearchBar(
        inputField = {
            InputField(
                query = query,
                onQueryChange = onQueryChange,
                onSearch = onSearch,
                expanded = false,
                onExpandedChange = {},
                label = label,
                color = tone?.card ?: MiuixTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.hasFocus },
            )
        },
        expanded = false,
        onExpandedChange = {},
        insideMargin = DpSize(0.dp, 0.dp),
        modifier = if (tone == null) modifier else modifier.drawWithContent {
            if (perch != null && rise > 0f) {
                val w = 38.dp.toPx()
                val h = w / perch.aspect
                clipRect(left = 0f, top = -h * 1.4f, right = size.width, bottom = 1.dp.toPx()) {
                    this@drawWithContent.drawSkinArt(perch, Offset(34.dp.toPx(), h * (1f - rise) - h + 1.dp.toPx()), w)
                }
            }
            drawContent()
            if (rise > 0f) {
                val stroke = 1.6.dp.toPx()
                drawRoundRect(
                    tone.accent, Offset(stroke / 2f, stroke / 2f), Size(size.width - stroke, size.height - stroke),
                    CornerRadius((size.height - stroke) / 2f), alpha = rise.coerceIn(0f, 1f), style = Stroke(stroke),
                )
            }
        },
    ) {}
}
