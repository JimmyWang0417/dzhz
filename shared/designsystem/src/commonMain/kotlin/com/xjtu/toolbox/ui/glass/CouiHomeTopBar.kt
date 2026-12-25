package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.ui.glass.coui.CouiText
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarButton
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarSurface
import com.xjtu.toolbox.ui.glass.coui.LocalCouiContentColor
import com.xjtu.toolbox.ui.glass.coui.LocalCouiDarkTheme
import com.xjtu.toolbox.ui.glass.coui.LocalCouiToolbarBackdrop
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme

/**
 * COUI 顶栏表面：背景铺渐进模糊 + 深灰叠色，把录好的表面通过 `LocalCouiToolbarBackdrop`
 * 交给顶栏按钮采样。
 *
 * 首页那条自定义顶栏（头像 + 三颗按钮）不是 COUI 的 AppBar 版式，只把背景换成这一层，
 * 所以单独开一个入口；[pageBackdrop] 为 null（经典风格、没有显卡加速）时只是实色底，内容原样画。
 */
@Composable
fun CouiHomeTopBarSurface(
    pageBackdrop: CouiPageBackdrop?,
    modifier: Modifier = Modifier,
    /** 背景不透明度，绘制阶段读；停在顶部时为 0。 */
    backgroundAlpha: () -> Float = { 1f },
    content: @Composable () -> Unit,
) {
    val backdrop = pageBackdrop.couiSource()
    if (backdrop == null) {
        // 经典风格：没有页面采样源。按钮仍然需要一颗 `LocalCouiToolbarBackdrop`
        // （COUI 原版 `TopAppBarButton` 会 checkNotNull），这里录一层实色当采样源：
        // 材质照原版画，只是采到的是这层底色而不是背后的画面。
        val solidBackdrop = rememberCouiBackdrop()
        // 经典风格 = 兜底：纯白 / 纯黑实底（不再用主题表面色，和所有兜底表面同一观感）。
        // 停在顶部时透出下面的头图，折叠时才铺实底
        val solid = if (LocalIsDarkTheme.current) Color.Black else Color.White
        Box(modifier) {
            // 只录这层实底，按钮放在外面：按钮采的就是它，录在一起就成了自己画自己
            Box(Modifier.matchParentSize().couiBackdrop(solidBackdrop).drawBehind { drawRect(solid, alpha = backgroundAlpha()) })
            CompositionLocalProvider(LocalCouiToolbarBackdrop provides solidBackdrop, content = content)
        }
        return
    }
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        CouiTopAppBarSurface(
            modifier = modifier,
            backdrop = backdrop,
            backgroundAlpha = backgroundAlpha,
            blockTouches = false,
            content = content,
        )
    }
}

/**
 * 顶栏动作按钮的公共入口：各页顶栏右上角的图标按钮、首页编辑态的齿轮 / 对勾都用它。
 *
 * 在顶栏表面里（`LocalCouiToolbarBackdrop` 有值）是 COUI `TopAppBarButton` 的移植：AGSL 材质、边缘光、
 * 内光晕、跟手、按压，40dp 视觉 + 48dp 交互尺寸。不在顶栏表面里（MIUIX 旧顶栏）时退回同尺寸的
 * 实底圆钮（[CouiToolbarActionButtonFallback]）。
 *
 * [content] 是按钮内容槽（一般是一颗 `Icon`），[enabled] 为 false 时点击不触发、内容变淡。
 */
@Composable
fun CouiToolbarActionButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable BoxScope.() -> Unit,
) {
    if (LocalCouiToolbarBackdrop.current == null) {
        CouiToolbarActionButtonFallback(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            content = content,
        )
        return
    }
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        CouiTopAppBarButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        ) {
            // 原版内容槽是 RowScope；对外仍按 BoxScope 提供，包一层保持既有调用方的语义。
            Box(contentAlignment = Alignment.Center) { content() }
        }
    }
}

/**
 * 顶栏上的胶囊文字按钮（如「发布」「提交」）：[CouiToolbarActionButton] 那套 `TopAppBarButton` 的
 * `text` 分支，宽 ≥ 60dp、高 40dp、内容水平留 12dp，宽高不等时自动用胶囊形状。
 * 不在顶栏表面里时退回同尺寸的实底胶囊（[CouiToolbarTextButtonFallback]）。
 */
@Composable
fun CouiToolbarTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    if (LocalCouiToolbarBackdrop.current == null) {
        CouiToolbarTextButtonFallback(
            text = text,
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
        )
        return
    }
    CompositionLocalProvider(LocalCouiDarkTheme provides LocalIsDarkTheme.current) {
        CouiTopAppBarButton(
            onClick = onClick,
            modifier = modifier,
            enabled = enabled,
            text = true,
        ) {
            CouiText(
                text = text,
                color = LocalCouiContentColor.current,
                maxLines = 1,
            )
        }
    }
}
