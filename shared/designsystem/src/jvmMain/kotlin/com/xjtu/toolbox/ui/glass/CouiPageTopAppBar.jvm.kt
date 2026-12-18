package com.xjtu.toolbox.ui.glass

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.ScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTopAppBar
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.rememberTopAppBarState
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Skiko 共用 MIUIX 顶栏的布局和折叠行为，采样材质由支持它的平台提供。 */
internal interface SkikoPageBackdrop : CouiPageBackdrop {
    fun topBarBackground(modifier: Modifier, surface: Color): Modifier
}

/**
 * 非 Android 的 [CouiTopBarScrollBehavior]：没有 COUI 折叠状态，包一层 MIUIX `ScrollBehavior`；
 * 回退的 MIUIX `TopAppBar` 再从里面取回原对象。
 */
private class MiuixCouiTopBarScrollBehavior(
    val scrollBehavior: ScrollBehavior,
) : CouiTopBarScrollBehavior {
    override val nestedScrollConnection: NestedScrollConnection get() = scrollBehavior.nestedScrollConnection
}

@Composable
actual fun rememberCouiTopAppBarScrollBehavior(): CouiTopBarScrollBehavior {
    val behavior = MiuixScrollBehavior(rememberTopAppBarState())
    return remember(behavior) { MiuixCouiTopBarScrollBehavior(behavior) }
}

/**
 * 非 Android 平台回退到 MIUIX 的顶栏，行为与改造前一致：
 * 大标题折叠仍交给 MIUIX 的 `TopAppBar`，钉死的 [pinned] 用小标题版。
 */
@Composable
actual fun CouiPageTopAppBar(
    title: String,
    largeTitle: String,
    modifier: Modifier,
    color: Color,
    scrollBehavior: CouiTopBarScrollBehavior?,
    pageBackdrop: CouiPageBackdrop?,
    subtitle: String?,
    titleColor: Color,
    pinned: Boolean,
    /**
     * 非 Android 的 MIUIX 顶栏没有「只给标题挂手势」的槽位：桌面 / Web 上也没有「标题左右滑切模块」
     * 这一档（那边是侧栏 / 标签栏导航），所以这里不消费它，行为与从前一致。
     */
    @Suppress("UNUSED_PARAMETER") titleModifier: Modifier,
    navigationIcon: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    bottomContent: @Composable () -> Unit,
    titleTabs: (@Composable () -> Unit)?,
    @Suppress("UNUSED_PARAMETER") titleSize: androidx.compose.ui.unit.TextUnit?,
) {
    val glass = pageBackdrop as? SkikoPageBackdrop
    val surface = MiuixTheme.colorScheme.surface
    val barModifier = glass?.topBarBackground(modifier, MiuixTheme.colorScheme.background) ?: modifier
    val resolvedColor = when {
        glass != null -> Color.Transparent
        // 浮动导航的宿主请求透明底时，缺少采样源也要保证标题可读。
        couiGlassBarSupported && color == Color.Transparent -> surface
        else -> color.takeOrElse { surface }
    }
    // MIUIX 顶栏没有「标签顶替标题」的版式：标签排在标题行下面
    val bottomContent: @Composable () -> Unit = if (titleTabs == null) bottomContent else {
        {
            androidx.compose.foundation.layout.Column {
                androidx.compose.foundation.layout.Box(Modifier.padding(horizontal = 16.dp)) { titleTabs() }
                bottomContent()
            }
        }
    }
    val miuixBehavior = (scrollBehavior as? MiuixCouiTopBarScrollBehavior)?.scrollBehavior
    if (pinned) {
        SmallTopAppBar(
            title = title.ifBlank { largeTitle },
            modifier = barModifier,
            color = resolvedColor,
            subtitle = subtitle.orEmpty(),
            scrollBehavior = miuixBehavior,
            navigationIcon = navigationIcon,
            actions = actions,
            bottomContent = bottomContent,
        )
        return
    }
    TopAppBar(
        title = title,
        largeTitle = largeTitle,
        subtitle = subtitle.orEmpty(),
        color = resolvedColor,
        modifier = barModifier,
        scrollBehavior = miuixBehavior,
        navigationIcon = navigationIcon,
        actions = actions,
        bottomContent = bottomContent,
    )
}
