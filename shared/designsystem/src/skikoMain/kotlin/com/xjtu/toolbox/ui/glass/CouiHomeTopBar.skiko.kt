package com.xjtu.toolbox.ui.glass

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer

/** 只淡入首页的模糊背景，不改变搜索、头像和操作按钮的透明度。没开玻璃的端（桌面、Web）铺实底。 */
@Composable
actual fun CouiHomeTopBarSurface(
    pageBackdrop: CouiPageBackdrop?,
    gradientColor: Color,
    modifier: Modifier,
    backgroundAlpha: () -> Float,
    content: @Composable () -> Unit,
) {
    val glass = pageBackdrop as? SkikoPageBackdrop
    if (glass == null) {
        // 停在顶部时透出下面的头图，折叠时才铺实底（同 COUI 顶栏）
        Box(modifier.drawBehind { drawRect(gradientColor, alpha = backgroundAlpha()) }) { content() }
        return
    }
    Box(modifier) {
        val background = Modifier.matchParentSize()
            .drawWithContent { if (backgroundAlpha() > 0f) drawContent() }
            .graphicsLayer { alpha = backgroundAlpha().coerceIn(0f, 1f) }
        Spacer(glass.topBarBackground(background, gradientColor))
        content()
    }
}

/** 没有 COUI AGSL：顶栏动作按钮退回半透明圆钮。 */
@Composable
actual fun CouiToolbarActionButton(
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
    content: @Composable BoxScope.() -> Unit,
) {
    CouiToolbarActionButtonFallback(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        content = content,
    )
}

/** 没有 COUI AGSL：胶囊文字按钮退回半透明胶囊。 */
@Composable
actual fun CouiToolbarTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean,
) {
    CouiToolbarTextButtonFallback(
        text = text,
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
    )
}
