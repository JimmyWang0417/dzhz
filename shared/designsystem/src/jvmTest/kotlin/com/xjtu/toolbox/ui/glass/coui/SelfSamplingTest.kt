package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.xjtu.toolbox.ui.glass.CouiHomeTopBarSurface
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * 控件画在自己采样的那一层里面时，图层会无限地画自己。
 * 出问题时不是断言失败，而是测试进程栈溢出、直接退出。
 */
@OptIn(ExperimentalComposeUiApi::class)
class SelfSamplingTest {
    @AfterTest fun reset() {
        DesktopGraphics.accelerated = false
    }

    /** 桌面和网页的首页进编辑态时，顶栏没有页面采样源。 */
    @Test fun topBarWithoutPageSourceDrawsItsButtons() = draw {
        CouiHomeTopBarSurface(pageBackdrop = null) { CouiToolbarActionButton(onClick = {}) {} }
    }

    @Test fun couiControlInsideItsOwnSource() = draw {
        val source = rememberCouiBackdrop()
        Box(Modifier.fillMaxSize().couiBackdrop(source).background(Color.Gray)) {
            CompositionLocalProvider(LocalCouiToolbarBackdrop provides source) { CouiToolbarActionButton(onClick = {}) {} }
        }
    }

    @Test fun backdropLibraryControlInsideItsOwnSource() = draw {
        val source = rememberLayerBackdrop()
        Box(Modifier.fillMaxSize().layerBackdrop(source).background(Color.Gray)) {
            Box(Modifier.size(40.dp).drawBackdrop(source, shape = { RectangleShape }, effects = {}))
        }
    }

    private fun draw(content: @Composable () -> Unit) {
        DesktopGraphics.accelerated = true
        val scene = ImageComposeScene(200, 200, Density(1f)) { XJTUToolBoxTheme(darkModeOverride = "light", dynamicColor = false) { content() } }
        try {
            repeat(8) { scene.render(it * 16_000_000L).close() }
        } finally {
            scene.close()
        }
    }
}
