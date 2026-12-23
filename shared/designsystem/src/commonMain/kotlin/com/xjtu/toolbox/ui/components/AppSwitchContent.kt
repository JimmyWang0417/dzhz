package com.xjtu.toolbox.ui.components

import com.xjtu.toolbox.ui.input.platformInputProfile
import com.xjtu.toolbox.ui.input.LocalInputProfile
import com.xjtu.toolbox.ui.input.InputProfile
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * 点标签（分段条、胶囊）后**整块内容换掉**时的过渡，全 App 一个节奏：
 * 按标签先后往左 / 往右滑三分之一屏并淡入淡出，高度跟着平滑变。
 *
 * 和别的切换手段的分工：
 * - 能左右滑着切的标签页 → [AppTabPager]；
 * - 同一个列表换一批项（筛选） → 列表项上 `Modifier.animateItem()`，留下的挪位、新出现的淡入；
 * - 一层一层点进去（文件夹、分类树） → [AppDrillContent]，标准的推入 / 退回。
 *
 * @param indexOf 状态在标签里排第几，决定往哪边滑；不给就只淡入淡出。
 */
@Composable
fun <S> AppSwitchContent(
    targetState: S,
    modifier: Modifier = Modifier,
    indexOf: ((S) -> Int)? = null,
    contentAlignment: Alignment = Alignment.TopStart,
    label: String = "appSwitch",
    content: @Composable (S) -> Unit,
) {
    val profile = LocalInputProfile.current
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentAlignment = contentAlignment,
        transitionSpec = { switchTransform(indexOf, profile) },
        label = label,
    ) { content(it) }
}

private const val SWITCH_MS = 300

private fun <S> AnimatedContentTransitionScope<S>.switchTransform(indexOf: ((S) -> Int)?, profile: InputProfile): ContentTransform {
    val from = indexOf?.invoke(initialState)
    val to = indexOf?.invoke(targetState)
    val size = SizeTransform(clip = false) { _, _ -> tween<IntSize>(profile.motionMs(SWITCH_MS), easing = FastOutSlowInEasing) }
    if (from == null || to == null || from == to) {
        return (fadeIn(tween(profile.motionMs(220), delayMillis = profile.motionMs(60))) togetherWith fadeOut(tween(profile.motionMs(140)))) using size
    }
    val dir = if (to > from) 1 else -1
    val slide = tween<IntOffset>(profile.motionMs(SWITCH_MS), easing = FastOutSlowInEasing)
    return slideInHorizontally(slide) { it / 3 * dir } + fadeIn(tween(profile.motionMs(240), delayMillis = profile.motionMs(40))) togetherWith
        slideOutHorizontally(slide) { -it / 3 * dir } + fadeOut(tween(profile.motionMs(140))) using size
}

/**
 * 一层一层点进去（文件夹、分类树）时的标准推入：新的一层从右侧整屏滑入，上一层往左让出四分之一并稍微变暗；
 * 退回时反过来。和 App 里子页面的推入是同一套节奏。
 *
 * @param depthOf 状态的层级（根是 0）：更深 = 推入，更浅 = 退回，同级 = 淡入淡出。
 */
@Composable
fun <S> AppDrillContent(
    targetState: S,
    depthOf: (S) -> Int,
    modifier: Modifier = Modifier,
    contentKey: (S) -> Any? = { it },
    label: String = "appDrill",
    content: @Composable (S) -> Unit,
) {
    val seeThrough = drillSeeThrough()
    val profile = LocalInputProfile.current
    AnimatedContent(
        targetState = targetState,
        modifier = modifier,
        contentKey = contentKey,
        transitionSpec = { drillTransform(depthOf(initialState), depthOf(targetState), seeThrough, profile) },
        label = label,
    ) { content(it) }
}

private const val DRILL_MS = 300

/** 退回进来的那层压到这么低：比任何推入层（正数）和初始层（0）都低。层级深度远小于它。 */
private const val BACK_Z_OFFSET = 1000f

/**
 * 标准推入 / 退回的过渡本身，给自己写 AnimatedContent 的页面用（要按层级之外的条件另作处理时）：
 * [toDepth] 更深 = 新的一层从右侧整屏滑入、上一层左让四分之一并变暗；更浅反过来；同级淡入淡出。
 * [profile] 决定时长，默认按平台。
 */
fun AnimatedContentTransitionScope<*>.drillTransform(
    fromDepth: Int,
    toDepth: Int,
    seeThrough: Boolean = false,
    profile: InputProfile = platformInputProfile,
): ContentTransform {
    val slide = tween<IntOffset>(profile.motionMs(DRILL_MS), easing = FastOutSlowInEasing)
    // 页面是透明的（铺了页面壁纸）时，被盖住的那层只压暗到 0.6 会从新的一层底下透出来、两页叠在一起（#938）：
    // 改成跟着滑动完全淡出 / 从 0 淡入，和 App 子页面导航对透明页的处理一致
    val dimmed = if (seeThrough) 0f else 0.6f
    return when {
        toDepth > fromDepth -> (slideInHorizontally(slide) { it } togetherWith
            slideOutHorizontally(slide) { -it / 4 } + fadeOut(tween(profile.motionMs(DRILL_MS)), targetAlpha = dimmed))
            // 推入：新的一层层级取深度（≥1），总在上一层之上
            .apply { targetContentZIndex = toDepth.toFloat() }
        toDepth < fromDepth -> (slideInHorizontally(slide) { -it / 4 } + fadeIn(tween(profile.motionMs(DRILL_MS)), initialAlpha = dimmed) togetherWith
            slideOutHorizontally(slide) { it })
            // 退回：上一层取 toDepth - 1000，总垫在正在退出的这一层下面。正在退出的那层可能是
            // 推入进来的（层级 = 深度 ≥ 1）、重新组合时的初始内容（默认 0）、或是上一次退回进来的
            // （fromDepth - 1000，比这次的 toDepth - 1000 大）；连续退回时也单调成立
            .apply { targetContentZIndex = toDepth.toFloat() - BACK_Z_OFFSET }
        else -> fadeIn(tween(profile.motionMs(200), delayMillis = profile.motionMs(60))) togetherWith fadeOut(tween(profile.motionMs(140)))
    } using SizeTransform(clip = false)
}

/** 推入的各层是不是透明的（铺了页面壁纸）：传给 [drillTransform] 的 seeThrough。 */
@Composable
fun drillSeeThrough(): Boolean = LocalPageWallpaper.current != null
