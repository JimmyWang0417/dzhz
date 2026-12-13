package com.xjtu.toolbox.ui.glass.coui.menu

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingRenderer
import com.xjtu.toolbox.ui.glass.coui.CouiFloatingSurface
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarButtonDefaults
import com.xjtu.toolbox.ui.glass.coui.LocalCouiToolbarBackdrop
import com.xjtu.toolbox.ui.glass.coui.couiFloatingSurface

/**
 * 按钮变形时面板上的「按钮皮」：和顶栏圆钮**同一个采样源、同一套材质和投影**画在此刻的轮廓上。
 *
 * 面板越接近按钮的大小，这层皮越实（尺寸进度 0→[SKIN_FADE] 之间从 1 淡到 0）：
 * - 打开：一开始画的就是按钮本身，面板长大时皮淡去、露出菜单材质；
 * - 收起：缩到按钮大小时已经是按钮的样子；最后硬切给真按钮（两张图一样，看不出接缝）。
 *   不能交叉淡化：两层半透明的同款玻璃叠着，中间覆盖不满、投影叠两层，会闪一下。
 *
 * 弹层是另一个窗口，但采样源按屏幕坐标换算（[com.xjtu.toolbox.ui.glass.coui.CouiBackdrop.draw]），
 * 在这里采顶栏的源和真按钮采到的是同一片内容。不在顶栏里（没有顶栏采样源）就不画，照旧交接。
 */
@Composable
internal fun CouiMenuMorphSkin(motion: CouiMenuMotion) {
    val backdrop = LocalCouiToolbarBackdrop.current ?: return
    // 告诉变形：交接时有一张一模一样的按钮垫着，可以硬切（见 CouiMenuMotion.skinned）
    androidx.compose.runtime.DisposableEffect(motion) {
        motion.skinned = true
        onDispose { motion.skinned = false }
    }
    val bounds = motion.morphBounds ?: return
    val style = CouiTopAppBarButtonDefaults.style()
    val material = remember(style) { style.material(false) }
    val shadow = remember(style) { style.shadow(false) }
    val renderer = remember { CouiFloatingRenderer.standalone() }
    val contentLayer = rememberGraphicsLayer()
    val start = bounds.start
    val density = LocalDensity.current
    val sizeDp = with(density) { Size(start.width, start.height).let { androidx.compose.ui.unit.DpSize(it.width.toDp(), it.height.toDp()) } }
    Box(
        Modifier
            .clearAndSetSemantics {}
            .size(sizeDp)
            .couiFloatingSurface(
                backdrop = backdrop,
                renderer = renderer,
                material = material,
                shadow = shadow,
                shape = style.circleShape,
                contentLayer = contentLayer,
                contourGlowEnabled = style.contourGlowEnabled,
                foregroundComposition = true,
            ) {
                val frame = motion.morphFrame
                val alpha = frame?.let { skinAlpha(it.sizeProgress) * it.alpha } ?: 0f
                val rect = frame?.rect ?: start
                // 节点固定是按钮大小、排在弹层原点：平移到此刻轮廓的中心，按轮廓缩放
                val sx = if (start.width > 0f) rect.width / start.width else 1f
                val sy = if (start.height > 0f) rect.height / start.height else 1f
                CouiFloatingSurface(
                    bounds = Rect(Offset(rect.center.x - start.width / 2f, rect.center.y - start.height / 2f), start.size),
                    scaleX = sx,
                    scaleY = sy,
                    cornerWeight = 2f,
                    alpha = alpha,
                    visible = alpha > 0.004f,
                )
            },
    ) {
        // 材质要一层内容；皮上不画图标（图标由 CouiMenuMorphIcon 带着走），录一层空的
        Box(Modifier.fillMaxSize().drawWithContent { contentLayer.record { this@drawWithContent.drawContent() } })
    }
}

/** 尺寸进度到这里，皮已完全淡去、只剩菜单材质。 */
private const val SKIN_FADE = 0.3f

private fun skinAlpha(sizeProgress: Float): Float {
    val t = (sizeProgress / SKIN_FADE).coerceIn(0f, 1f)
    return 1f - t * t * (3f - 2f * t)
}
