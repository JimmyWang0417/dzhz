package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppChipTabRow
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.glass.CouiGlassBottomBar
import com.xjtu.toolbox.ui.glass.CouiGlassPanel
import com.xjtu.toolbox.ui.glass.CouiIconMenu
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.CouiToolbarTextButton
import com.xjtu.toolbox.ui.glass.GlassTab
import com.xjtu.toolbox.ui.glass.GlassWindow
import com.xjtu.toolbox.ui.glass.rememberCouiPageBackdrop
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import top.yukonga.miuix.kmp.basic.Text

/**
 * 桌面和网页那条路上把 COUI 控件真画一遍：着色器编得过、画得出东西、不抛异常。
 * 只看「有没有」，不比对像素。想看图时给环境变量 `COUI_SCENE_DIR` 指一个目录。
 *
 * 截图里圆钮、底栏的玻璃是空的，属正常：这里用 CPU 画，材质着色器要求导数（`fwidth`），只有显卡会算。
 */
@OptIn(ExperimentalComposeUiApi::class)
class CouiSceneTest {
    @AfterTest fun reset() {
        DesktopGraphics.accelerated = false
        AppSkins.select(null)
    }

    @Test fun glassControlsDraw() = draw("light", dark = false)

    @Test fun glassControlsDrawInTheDark() = draw("dark", dark = true)

    @Test fun glassControlsFollowTheTheme() {
        AppSkins.select(AppSkins.all.first())
        draw("skin", dark = false)
    }

    @Test fun withoutAccelerationTheControlsStillDraw() = draw("software", dark = false, accelerated = false)

    private fun draw(name: String, dark: Boolean, accelerated: Boolean = true) {
        DesktopGraphics.accelerated = accelerated
        val menu = mutableStateOf(false)
        val scene = ImageComposeScene(420, 720, Density(1f)) {
            XJTUToolBoxTheme(darkModeOverride = if (dark) "dark" else "light", dynamicColor = false) {
                GlassWindow(glass = accelerated) { Controls(menu.value) { menu.value = it } }
            }
        }
        try {
            fun render(from: Int, frames: Int, suffix: String): Bitmap {
                lateinit var bitmap: Bitmap
                repeat(frames) { index ->
                    scene.render((from + index) * 16_000_000L).use { image ->
                        if (index == frames - 1) {
                            bitmap = Bitmap.makeFromImage(image)
                            save(image, "$name-$suffix")
                        }
                    }
                }
                return bitmap
            }
            render(0, 6, "page").use { page ->
                assertTrue(page.varies(12 until 408, 640 until 700), "底栏那一条什么都没画")
                assertTrue(page.varies(12 until 408, 150 until 190), "分段条那一条什么都没画")
            }
            menu.value = true
            render(6, 90, "menu").use { open ->
                assertTrue(open.varies(200 until 408, 60 until 200), "菜单没有画出来")
            }
            menu.value = false
            render(96, 90, "closed").close()
        } finally {
            scene.close()
        }
    }

    private fun Bitmap.varies(xs: IntRange, ys: IntRange): Boolean =
        ys.flatMap { y -> xs.step(4).map { x -> getColor(x, y) } }.distinct().size > 8

    private fun save(image: Image, name: String) {
        val dir = System.getenv("COUI_SCENE_DIR") ?: return
        File(dir, "$name.png").writeBytes(checkNotNull(image.encodeToData()).bytes)
    }

    @Composable
    private fun Controls(menuOpen: Boolean, onMenu: (Boolean) -> Unit) {
        val page = rememberCouiPageBackdrop()
        val bar = page?.createBarBackdrop()
        Box(Modifier.fillMaxSize()) {
            Box((page?.recordInto(Modifier) ?: Modifier).fillMaxSize().background(
                Brush.linearGradient(listOf(Color(0xFF3F7DF0), Color(0xFFF4C05A), Color(0xFFE2577A))),
            )) {
                Text("正文正文正文", Modifier.padding(top = 60.dp, start = 24.dp))
            }
            Column {
                CouiPageTopAppBar(
                    title = "课表",
                    pageBackdrop = page,
                    pinned = true,
                    actions = {
                        CouiToolbarTextButton("发布", onClick = {})
                        CouiIconMenu(menuOpen, onMenu, icon = { Text("⋯") }) {
                            option("第一项", selected = true) {}
                            option("第二项") {}
                            divider()
                            submenu("更多") { option("子项") {} }
                        }
                    },
                )
                Box(Modifier.height(90.dp).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                    AppSegmentedTabs(listOf("日", "周", "学期"), 1, {})
                }
                AppChipTabRow(listOf("全部", "必修", "选修"), "必修", {}, { it })
                CouiGlassPanel(page, Modifier.padding(24.dp)) { Box(Modifier.size(240.dp, 80.dp)) { Text("面板") } }
            }
            if (bar != null) Box(Modifier.align(Alignment.BottomCenter)) {
                CouiGlassBottomBar(bar, List(4) { GlassTab(it) { Text("格") } }, 1, {}, maxWidth = 300.dp)
            } else {
                Text("经典底栏", Modifier.align(Alignment.BottomCenter).padding(24.dp))
            }
        }
    }
}
