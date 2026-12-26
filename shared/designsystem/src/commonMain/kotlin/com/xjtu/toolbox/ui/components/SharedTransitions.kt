package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.input.platformInputProfile
import com.xjtu.toolbox.ui.input.InputProfile
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentScope
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.OverlayClip
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding

/*
 * 页面内的「一镜到底」（共享元素过渡）：列表里的一块（卡片、色带、封面、头像）飞到详情页里对应的那一块。
 *
 * 用法：
 * 1. 页面内切换的 AnimatedContent 换成 [SharedAnimatedContent]（它包一层 SharedTransitionLayout，
 *    并把两个作用域经 CompositionLocal 交给里面的页面）；
 * 2. 卡片点开是一整页时，页面最外层挂 [sharedPage]、卡片挂同键的 [sharedContainer]；页面里
 *    两端对应的那块各挂一个同键的 [sharedContainer]（外框长过去、内容交叉淡化）或 [sharedElementOf]（同一个东西原样飞过去）。
 * 拿不到作用域（不在 SharedAnimatedContent 里、桌面单页、预览）时两个修饰符什么都不做，可以放心挂。
 *
 * 只适用于同一个 AnimatedContent 里的两页。跨路由（导航库换页）不支持共享元素，用 nav 的卡片放大转场（ExpandOrigins）。
 */

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalSharedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }
private val LocalSharedViewportSize = compositionLocalOf { IntSize.Zero }

/**
 * 共享过渡时两页之间默认的淡入淡出：飞的是那块共享的元素，整页再横滑就乱了。
 * [durationMillis] 是触屏的时长，按 [profile]（默认按平台）换算。
 */
fun sharedFade(durationMillis: Int = 320, profile: InputProfile = platformInputProfile): ContentTransform =
    fadeIn(tween(profile.motionMs(durationMillis))) togetherWith fadeOut(tween(profile.motionMs(durationMillis)))

/** 带共享过渡作用域的 AnimatedContent；参数与 AnimatedContent 相同。 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun <S> SharedAnimatedContent(
    targetState: S,
    modifier: Modifier = Modifier,
    transitionSpec: AnimatedContentTransitionScope<S>.() -> ContentTransform = { sharedFade() },
    contentAlignment: Alignment = Alignment.TopStart,
    label: String = "SharedAnimatedContent",
    contentKey: (targetState: S) -> Any? = { it },
    content: @Composable AnimatedContentScope.(targetState: S) -> Unit,
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val transition = updateTransition(targetState, label = label)
    // 换页期间（约 300ms，一镜到底或横滑）吃掉子列表的滚动与甩动：飞的那几块按目标在布局里的位置落地，这时滚动让落点一路漂、
    // 滚出屏幕被回收落点就没了；下拉刷新与回弹拿的是列表剩下的量，吃光了也不触发（返回社区列表途中快速滑动时的错位）。
    // 只拦滚动、不拦触摸：点击、长按照常立刻响应，飞行中再点会打断这次转场、从当前位置飞向新目标
    val moving by rememberUpdatedState(contentKey(transition.currentState) != contentKey(transition.targetState))
    val holdScroll = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (moving) available else Offset.Zero
            override suspend fun onPreFling(available: Velocity): Velocity =
                if (moving) available else Velocity.Zero
        }
    }
    // 外层 Box 承接原先给 SharedTransitionLayout 的修饰符；propagateMinConstraints 让里面照旧撑满
    Box(modifier.onSizeChanged { viewportSize = it }.nestedScroll(holdScroll), propagateMinConstraints = true) {
        SharedTransitionLayout {
            val shared = this
            transition.AnimatedContent(
                transitionSpec = transitionSpec,
                contentAlignment = contentAlignment,
                contentKey = contentKey,
            ) { state ->
                CompositionLocalProvider(
                    LocalSharedTransitionScope provides shared,
                    LocalSharedVisibilityScope provides this,
                    LocalSharedViewportSize provides viewportSize,
                ) { content(state) }
            }
        }
    }
}

/**
 * 容器变形：外框从这一端的位置、大小长到另一端，内容交叉淡化。[shape] 是飞行途中的裁切形状。
 * 两端圆角、内容不同也没关系（卡片 → 详情页的信息卡、课程色带 → 页头大色带）。
 *
 * 飞行裁切会同时与页面可见范围（扣除底栏预留 [LocalTabBottomPadding]）、外层共享容器此刻的外框求交，
 * 防止过高元素越出视口盖住底栏、越出还没长大的外框。
 *
 * [alignment] 是外框比内容高时内容靠哪边；另一端是整页（[sharedPage]）时靠顶边。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedContainer(key: Any, shape: Shape, alignment: Alignment = Alignment.Center): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    val viewport = LocalSharedViewportSize.current
    val bottomReserve = LocalTabBottomPadding.current
    val overlayClip = remember(shape, viewport, bottomReserve) {
        ViewportOverlayClip(shape, viewport, bottomReserve)
    }
    return with(shared) {
        this@sharedContainer.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, alignment),
            clipInOverlayDuringTransition = overlayClip,
        )
    }
}

/**
 * 卡片长成整页的那一端：挂在页面最外层，和列表里那张卡片的 [sharedContainer] 同键。
 *
 * 整页一直都在，页面里滚到哪儿都能缩回卡片；页面最多和屏幕一样高，再长的内容也不会撑出去。
 * 内容按宽度等比缩放、顶边对齐，不重新排版；圆角从卡片的 [cornerRadius] 收到直角。
 * 页面里的标题、头像照常挂 [sharedText]、[sharedContainer]，各自飞到位。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedPage(key: Any, cornerRadius: Dp): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    val viewport = LocalSharedViewportSize.current
    val radius = visibility.transition.animateDp(label = "sharedPageCorner") { if (it == EnterExitState.Visible) 0.dp else cornerRadius }
    val overlayClip = remember(viewport, radius) {
        // 圆角在裁切时才读，跟着动画变
        val shape = object : Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline =
                RoundedCornerShape(radius.value).createOutline(size, layoutDirection, density)
        }
        ViewportOverlayClip(shape, viewport, 0.dp)
    }
    return with(shared) {
        this@sharedPage.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.TopCenter),
            clipInOverlayDuringTransition = overlayClip,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
private class ViewportOverlayClip(
    private val shape: Shape,
    private val viewport: IntSize,
    private val bottomReserve: Dp,
) : OverlayClip {
    private val shapePath = Path()
    private val viewportPath = Path()

    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path {
        shapePath.rewind()
        shapePath.addOutline(shape.createOutline(bounds.size, layoutDirection, density))
        shapePath.translate(bounds.topLeft)
        val outer = sharedContentState.parentSharedContentState?.clipPathInOverlay
        if (outer != null) shapePath.op(shapePath, outer, PathOperation.Intersect)
        if (viewport.width <= 0 || viewport.height <= 0) return shapePath

        val reservePx = with(density) { bottomReserve.toPx() }.coerceAtLeast(0f)
        val visibleHeight = (viewport.height.toFloat() - reservePx).coerceAtLeast(0f)
        // 元素完全在可见范围内时直接按自身形状裁切，省去路径求交
        if (bounds.left >= 0f && bounds.top >= 0f && bounds.right <= viewport.width && bounds.bottom <= visibleHeight) {
            return shapePath
        }
        viewportPath.rewind()
        viewportPath.addRect(Rect(0f, 0f, viewport.width.toFloat(), visibleHeight))
        return Path.combine(PathOperation.Intersect, shapePath, viewportPath)
    }
}

/**
 * 文字飞过去（卡片上的课名 → 页头大标题）：按缩放过渡，飞行途中不重新排版，
 * 两端字号、行宽不同也不会半路换行、被裁。两端挂同一个 [key]。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedText(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    return with(shared) {
        this@sharedText.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.FillWidth, Alignment.CenterStart),
        )
    }
}

/**
 * 正文展开 / 收起（列表卡片的两行摘要 ↔ 详情页的整篇正文）：两端的字都按自己的大小画、不缩放，
 * 只是可见的框从这一端的高度长到另一端，像把正文拉开、收回。飞行途中同样按页面可见范围裁切。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedReveal(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    val viewport = LocalSharedViewportSize.current
    val bottomReserve = LocalTabBottomPadding.current
    val overlayClip = remember(viewport, bottomReserve) {
        ViewportOverlayClip(androidx.compose.ui.graphics.RectangleShape, viewport, bottomReserve)
    }
    return with(shared) {
        this@sharedReveal.sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.None, Alignment.TopStart),
            clipInOverlayDuringTransition = overlayClip,
        )
    }
}

/**
 * 页面底部的常驻栏（帖子详情的回帖栏）：转场期间画在共享元素的浮层之上，飞行中的正文、图片盖不住它；
 * 跟着页面从底部滑入、滑出，不会在退场时干等共享元素落定。
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedBottomBar(): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    return with(shared) {
        with(visibility) {
            this@sharedBottomBar
                .renderInSharedTransitionScopeOverlay(zIndexInOverlay = 1f)
                .animateEnterExit(
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInVertically { it },
                    exit = androidx.compose.animation.fadeOut() + androidx.compose.animation.slideOutVertically { it },
                )
        }
    }
}

/** 同一个东西原样飞过去（封面、头像、图标）：两端内容一样，只是位置和大小不同。 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedElementOf(key: Any): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalSharedVisibilityScope.current ?: return this
    return with(shared) {
        this@sharedElementOf.sharedElement(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
        )
    }
}
