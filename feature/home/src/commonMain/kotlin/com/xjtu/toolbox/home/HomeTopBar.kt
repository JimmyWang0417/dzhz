package com.xjtu.toolbox.home

import com.xjtu.toolbox.ui.components.RefreshActionButton
import com.xjtu.toolbox.ui.input.LocalInputProfile
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import com.xjtu.toolbox.ui.glass.ProvideGlassHostTransform
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import com.xjtu.toolbox.ui.components.JiaoxiaoxiAvatar
import com.xjtu.toolbox.ui.glass.CouiHomeTopBarSurface
import com.xjtu.toolbox.ui.glass.CouiPageBackdrop
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 首页的折叠顶栏：左侧「交小西」头像（随上滑淡入放大），功能圆钮全在右上角；
 * 编辑态左边是「编辑主页」，右边齿轮 + 对勾。
 *
 * **经典分类卡与卡片组共用这一份**，切换「功能区」时顶栏不该跟着变。
 * 背景是 COUI 顶栏表面（[CouiHomeTopBarSurface]，底色渐隐），三颗宿主按钮
 * 走 COUI `TopAppBarButton`（采样同一层表面）。首页这条自定义版式（头像 + 上滑出现的小图标）
 * 不用 COUI AppBar 组件，只用它的背景。
 */
@Composable
internal fun HomeTopBar(
    /** 折叠进度 0（停在顶部）→ 1（刊头完全滚走）。 */
    progress: () -> Float,
    /** 状态栏高度：顶栏内容从它下面开始。 */
    topInset: Dp,
    /** 本页正文采样源（背景 + 滚动内容），交给顶栏按钮采样；null = 经典风格，实色底。 */
    pageBackdrop: CouiPageBackdrop?,
    onTapCollapsed: () -> Unit,
    /** 右上角那一排宿主按钮（`:app` 是搜索、通知）。null = 这一端没有这排按钮。 */
    actions: (@Composable () -> Unit)?,
    /** 顶栏中段的可展开搜索（`:app` 是 COUI 搜索组件）；null = 这一端没有。 */
    searchContent: (@Composable () -> Unit)? = null,
    /** 搜索展开态：收起头像，把中段整段让给搜索组件。 */
    searching: Boolean = false,
    /** 编辑态：左侧换成「编辑主页」，右侧换成齿轮 + 对勾。 */
    editing: Boolean = false,
    onHomeSettings: () -> Unit = {},
    onSaveEdit: () -> Unit = {},
    /** 停在顶部时左侧的问好（见 [HomeGreeting]），上滑淡出、换成头像；null = 不画。 */
    greeting: (@Composable () -> Unit)? = null,
    /** 首页下拉刷新还在后台拉：头像露出来、外圈转一道细环（#1055）。 */
    refreshing: Boolean = false,
    /** 指针档代替下拉的刷新按钮；null = 这一端不能刷新。触屏档不显示。 */
    onRefresh: (() -> Unit)? = null,
) {
    val refreshButton = onRefresh?.takeIf { LocalInputProfile.current.isPointer }
    // 经 rememberUpdatedState 读最新的 progress：刊头量完高度后折叠区间会变，只记第一份会判早。
    // 折叠判据放 derivedStateOf：滚动时每帧都在变，直接读会让整条顶栏跟着重组。
    val latestProgress by rememberUpdatedState(progress)
    val collapsed by remember { derivedStateOf { latestProgress() > 0.5f } }
    val fog: () -> Float = remember { { (latestProgress() / 0.3f).coerceIn(0f, 1f) } }
    // 搜索结果层是淡入的（见 HomeSearchLayer）：盖满之前底下还是滚过的首页，雾得留着，
    // 等它完全盖住再撤，否则展开那一两百毫秒里顶栏下面是没糊的首页（#1023）。
    // 盖满后底下是实底，雾撤掉看不出来；收起时立刻恢复，淡出期间照常糊。
    val searchCover = animateFloatAsState(
        if (searching) 1f else 0f,
        tween(if (searching) SEARCH_FADE_IN_MS else SEARCH_FADE_OUT_MS),
        label = "searchCover",
    )
    val barFog: () -> Float = remember { { if (searchCover.value >= 1f) 0f else fog() } }
    // 首页圆钮常驻玻璃底（不像各页那样停在顶部时只剩图标）：搜索钮自带底，铃铛等也得一样；首页叠在壁纸上，有底更好认
    CouiHomeTopBarSurface(
        pageBackdrop = pageBackdrop,
        gradientColor = MiuixTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
        // 停在顶部不画背景，随折叠淡入；搜索页是一张实底的新页面，顶上不留首页的雾
        backgroundAlpha = barFog,
    ) {
        Box(Modifier.fillMaxWidth().height(topInset + BAR_HEIGHT)) {
            // 折叠后点顶栏空白回到顶部；展开时不拦截（内容本来就在上面）
            Box(
                Modifier
                    .matchParentSize()
                    .then(
                        if (collapsed && !editing) {
                            Modifier.clickable(interactionSource = null, indication = null, onClick = onTapCollapsed)
                        } else {
                            Modifier
                        },
                    ),
            )

            // 编辑态的标题靠左，让人一眼知道现在在摆桌面
            Box(
                Modifier
                    .matchParentSize()
                    .padding(top = topInset, start = 20.dp)
                    .height(BAR_HEIGHT),
                contentAlignment = Alignment.CenterStart,
            ) {
                AnimatedContent(editing, transitionSpec = { BarSwap }, label = "barTitle") { edit ->
                    if (edit) {
                        Text(
                            "编辑主页",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MiuixTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = topInset)
                    .height(BAR_HEIGHT)
                    // end 用 12dp：按钮自身还有 4dp 内边距，视觉右边距 = 16dp，
                    // 与 COUI 顶栏（horizontalPadding 12dp + 4dp）和其他页面一致。
                    .padding(start = 20.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val lift = Modifier.graphicsLayer {
                    translationY = if (greeting != null) 0f else -BUTTON_LIFT.toPx() * (1f - progress())
                }
                // 搜索展开时头像当帧让出宽度、只做淡出：搜索组件在展开第一帧记下终点，
                // 头像若边收窄边让位，终点会偏右一个头像宽，取消胶囊先溢出、动画结束再跳回
                val avatarAlpha by animateFloatAsState(
                    if (searching) 0f else 1f,
                    tween(if (searching) 140 else 200),
                    label = "homeBarAvatar",
                )
                Box(
                    lift
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(if (searching) 0 else placeable.width, placeable.height) { placeable.place(0, 0) }
                        }
                        .graphicsLayer { alpha = avatarAlpha },
                ) {
                    AnimatedContent(editing, transitionSpec = { BarSwap }, label = "barLeading") { edit ->
                        if (!edit) HomeBarAvatar(
                            // 停在顶部时这里是问好：头像等它淡完（折叠过半）才出来，刷新的转圈也交给网络状态那个点
                            progress = if (greeting == null) progress else { { ((progress() - 0.5f) * 2f).coerceIn(0f, 1f) } },
                            refreshing = refreshing && (greeting == null || collapsed),
                        )
                    }
                }
                if (!editing && searchContent != null) {
                    Box(Modifier.weight(1f).then(lift)) { searchContent() }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Box(lift) {
                    AnimatedContent(
                        editing,
                        transitionSpec = { GlassBarSwap },
                        contentAlignment = Alignment.CenterEnd,
                        label = "barActions",
                    ) { edit ->
                        // 缩放和透明度都交给按钮自己画（见 GlassHostTransform），节奏同 BarSwap
                        val scale = transition.animateFloat(
                            transitionSpec = {
                                if (targetState == EnterExitState.Visible) tween(220, delayMillis = 60) else tween(120)
                            },
                            label = "barActionsScale",
                        ) { if (it == EnterExitState.Visible) 1f else SWAP_SCALE }
                        val alpha = transition.animateFloat(
                            transitionSpec = {
                                if (targetState == EnterExitState.Visible) tween(200, delayMillis = 60) else tween(120)
                            },
                            label = "barActionsAlpha",
                        ) { if (it == EnterExitState.Visible) 1f else 0f }
                        ProvideGlassHostTransform(scale = { scale.value }, alpha = { alpha.value }) {
                        if (edit) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CouiToolbarActionButton(onClick = onHomeSettings) {
                                    Icon(
                                        Icons.Default.Settings,
                                        contentDescription = "主页设置",
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                                CouiToolbarActionButton(onClick = onSaveEdit) {
                                    Icon(
                                        Icons.Default.Check,
                                        contentDescription = "保存布局",
                                        tint = MiuixTheme.colorScheme.onSurface,
                                        modifier = Modifier.size(24.dp),
                                    )
                                }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (!searching) refreshButton?.let { RefreshActionButton(it) }
                                actions?.invoke()
                            }
                        }
                        }
                    }
                }
            }

            // 只画不接触摸：触摸归滚动内容里同一位置那份透明的（见 HomeGreeting）
            if (greeting != null && !editing && !searching && !collapsed) {
                Box(
                    Modifier
                        .padding(top = topInset, start = 20.dp, end = 20.dp)
                        // 比一栏高：往下长到头图上
                        .wrapContentHeight(Alignment.Top, unbounded = true)
                        .graphicsLayer {
                            val f = (progress() * 2f).coerceIn(0f, 1f)
                            alpha = 1f - f
                            translationY = -BAR_HEIGHT.toPx() * progress()
                        },
                    contentAlignment = Alignment.CenterStart,
                ) { greeting() }
            }
        }
    }
}

/** 小字那一排右边给搜索、消息两颗圆钮让出的宽度（从屏幕边算）。 */
internal val GREETING_END = 118.dp

/**
 * 顶栏左侧的「交小西」头像：随上滑淡入、由 0.78 放大到 1，停在顶部时看不见。
 * [refreshing] 时停在顶部也露出来，外圈转一道细环；下拉圈早早收起后，靠它知道后台还在拉（#1055）。
 */
@Composable
private fun HomeBarAvatar(progress: () -> Float, refreshing: Boolean) {
    val busy = animateFloatAsState(
        if (refreshing) 1f else 0f,
        tween(if (refreshing) 220 else 360),
        label = "homeBarBusy",
    )
    val ringColor = MiuixTheme.colorScheme.primary
    // 环画在头像格子外面：这一层不能带 graphicsLayer，带了透明度会进离屏图，格子外的部分被裁掉
    Box(
        Modifier.size(28.dp).then(
            if (busy.value > 0f) Modifier.busyRing(ringColor, alpha = { busy.value }) else Modifier,
        ),
    ) {
        JiaoxiaoxiAvatar(
            Modifier.matchParentSize().graphicsLayer {
                val f = maxOf(progress(), busy.value)
                alpha = f
                scaleX = 0.78f + 0.22f * f
                scaleY = scaleX
            },
        )
    }
}

/** 头像外圈的转环：一圈淡底加一段弧。只在要显示时挂上，平时不跑无限动画。 */
@Composable
private fun Modifier.busyRing(color: Color, alpha: () -> Float): Modifier {
    val angle = rememberInfiniteTransition(label = "homeBarRing").animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "homeBarRingAngle",
    )
    return drawBehind {
        val stroke = 1.5.dp.toPx()
        val radius = size.minDimension / 2f + 2.5.dp.toPx() + stroke / 2f
        val topLeft = Offset(center.x - radius, center.y - radius)
        val arcSize = Size(radius * 2f, radius * 2f)
        val a = alpha()
        drawCircle(color, radius, center, alpha = 0.18f * a, style = Stroke(stroke))
        drawArc(
            color, angle.value - 90f, 100f, useCenter = false,
            topLeft = topLeft, size = arcSize, alpha = a,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

/** 顶栏在常规 / 编辑两套按钮之间切换：旧的缩小淡出，新的放大淡入。 */
private val BarSwap = ContentTransform(
    targetContentEnter = fadeIn(tween(200, delayMillis = 60)) + scaleIn(tween(220, delayMillis = 60), initialScale = SWAP_SCALE),
    initialContentExit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = SWAP_SCALE),
    sizeTransform = SizeTransform(clip = false),
)

/**
 * 同一套切换给玻璃按钮用：容器只管新旧两组的进出时序，自己不淡也不缩——缩放和透明度
 * 由按钮按宿主变换自己画（[ProvideGlassHostTransform]）。容器一淡入淡出，半透明的那一两百毫秒
 * 两颗圆钮就画进一张按容器大小的离屏图，投影被裁出矩形切边（#992）；套缩放则采样位置晚一帧。
 * 退场那组不会被立刻撤掉：它所在的 Transition 要等挂在上面的子动画（下面 `transition.animateFloat`
 * 的透明度、缩放）都走完才到 PostExit，到了才移除。
 */
private val GlassBarSwap = ContentTransform(
    targetContentEnter = EnterTransition.None,
    initialContentExit = ExitTransition.None,
    sizeTransform = SizeTransform(clip = false),
)

private const val SWAP_SCALE = 0.8f

/**
 * 首页搜索结果层。放在录进顶栏采样层的那一层里（顶栏糊的就是它），结果从顶栏下面开始排、能滚到顶栏下面；
 * [topPadding] 交给结果列表当顶部留白。
 */
@Composable
internal fun HomeSearchLayer(visible: Boolean, topPadding: Dp, content: (@Composable (topPadding: Dp) -> Unit)?) {
    if (content == null) return
    // 搜索页盖住整个首页：底栏一起收掉
    val chrome = com.xjtu.toolbox.ui.LocalShellChromeHidden.current
    androidx.compose.runtime.DisposableEffect(visible, chrome) {
        if (visible) chrome?.value = true
        onDispose { if (visible) chrome?.value = false }
    }
    androidx.compose.animation.AnimatedVisibility(visible, enter = fadeIn(tween(SEARCH_FADE_IN_MS)), exit = fadeOut(tween(SEARCH_FADE_OUT_MS))) {
      // 实底页面：里面按没有壁纸画，状态栏图标也不用白的
      com.xjtu.toolbox.ui.components.OpaquePageOverWallpaper {
        Box(
            Modifier.fillMaxSize()
                .background(MiuixTheme.colorScheme.surface)
                .pointerInput(Unit) {
                    // 子控件先收到按下；消费空白处的按下，避免外层首页把长按当成编辑操作。
                    awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() }
                },
        ) { content(topPadding) }
      }
    }
}

/** 搜索结果层淡入 / 淡出的时长；顶栏撤雾按同一节奏等它盖满。 */
private const val SEARCH_FADE_IN_MS = 200
private const val SEARCH_FADE_OUT_MS = 160

/** 首页折叠顶栏（状态栏以下）的高度，几颗圆钮在里面居中。 */
internal val BAR_HEIGHT = 52.dp

/** 展开时圆钮比顶栏正中上移的距离：顶栏里圆钮上方正好留这么多，不会顶进状态栏。 */
private val BUTTON_LIFT get() = (BAR_HEIGHT - 36.dp) / 2 - 2.dp
