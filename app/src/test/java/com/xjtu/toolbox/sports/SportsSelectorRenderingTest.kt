package com.xjtu.toolbox.sports

import android.graphics.Bitmap
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.SportsTerm
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.SlowPressIndication
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SportsSelectorRenderingTest {
    @get:Rule val compose = createComposeRule()

    @Test fun heldPressChangesTheCardButLeavesRoundedCornersClear() {
        compose.setContent {
            MiuixTheme {
                // 和 App 主题同一份按压反馈（XJTUToolBoxTheme 里提供的就是它）：裸 MiuixTheme 的默认反馈随 miuix 版本变，测不到 App 实际画的
                val tint = MiuixTheme.colorScheme.onSurface
                CompositionLocalProvider(LocalIndication provides remember(tint) { SlowPressIndication(tint) }) {
                    Box(Modifier.fillMaxSize().background(Color(0xFFE7EEF6)).padding(16.dp)) {
                        SportsChoice("学期", "2026~2027学年上学期", {})
                    }
                }
            }
        }
        val selector = compose.onNodeWithText("学期")
        val card = selector.fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot()
        val rootBounds = root.fetchSemanticsNode().boundsInRoot
        val before = root.captureToImage().asAndroidBitmap()
        compose.mainClock.autoAdvance = false
        selector.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(800)
        val pressed = root.captureToImage().asAndroidBitmap()
        try {
            val left = (card.left - rootBounds.left).toInt() + 1
            val top = (card.top - rootBounds.top).toInt() + 1
            val right = (card.right - rootBounds.left).toInt() - 2
            val bottom = (card.bottom - rootBounds.top).toInt() - 2
            listOf(left to top, right to top, left to bottom, right to bottom).forEach { (x, y) ->
                assertEquals("Held feedback must stay inside the rounded card", before.getPixel(x, y), pressed.getPixel(x, y))
                assertEquals(Color(0xFFE7EEF6).toArgb(), pressed.getPixel(x, y))
            }
            val middleX = (card.center.x - rootBounds.left).toInt()
            val middleY = (card.center.y - rootBounds.top).toInt()
            assertNotEquals("The press feedback must actually be active", before.getPixel(middleX, middleY), pressed.getPixel(middleX, middleY))
            val output = File("build/reports/sports-ui").apply { mkdirs() }
            File(output, "selector-pressed.png").outputStream().use { pressed.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally {
            selector.performTouchInput { up() }
            compose.mainClock.autoAdvance = true
        }
    }
}
