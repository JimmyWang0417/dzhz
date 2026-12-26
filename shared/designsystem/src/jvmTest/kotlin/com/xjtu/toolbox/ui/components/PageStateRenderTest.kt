package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.ui.skin.SkinWallpaper
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.jetbrains.skia.Image
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 四种状态都接上了主题的图。离屏渲染，不开窗口；想看图时给环境变量 `COUI_SCENE_DIR` 指一个目录。 */
@OptIn(ExperimentalComposeUiApi::class)
class PageStateRenderTest {
    @AfterTest fun reset() = AppSkins.select(null)

    @Test fun everyStateFollowsTheTheme() {
        val states = mapOf<String, @Composable () -> Unit>(
            "loading" to { LoadingState("正在加载…") },
            "empty" to { EmptyState("今天一节课都没有", "好好休息") },
            "error" to { ErrorState("无法连接到服务器，请检查网络", onRetry = {}) },
            "closed" to { ErrorState("未到预约时间", onRetry = {}) },
        )
        for ((name, content) in states) {
            AppSkins.select(null)
            val plain = render("state-$name", dark = false, content)
            AppSkins.select(AppSkins.find("cat"))
            val themed = render("state-$name-cat", dark = false, content)
            render("state-$name-cat-dark", dark = true, content)
            assertFalse(plain.contentEquals(themed), "$name 没跟着主题变")
        }
    }

    @Test fun compactAndToast() {
        AppSkins.select(AppSkins.find("cat"))
        render("state-compact-cat", dark = false) {
            Column {
                ErrorState("提交记录没拉到", onRetry = {}, compact = true)
                EmptyState("这个榜还是空的", "打一局就是第一名", compact = true)
            }
        }
        render("toast-cat", dark = false) { AppToastHost(AppToastState().also { it.preview("已添加 3 个屏蔽词") }, bottomPadding = 24.dp) }
    }

    @Test fun onlyFullPageStateTextChangesOnUserWallpaper() {
        val custom = PageWallpaper("test", 0)
        val system = PageWallpaper("", 0, system = true)
        val skin = PageWallpaper("", 0, skin = SkinWallpaper(listOf(Color.White, Color.Black)))
        fun draw(wallpaper: PageWallpaper?, compact: Boolean = false): ByteArray {
            val scene = ImageComposeScene(720, 620, Density(2f)) {
                XJTUToolBoxTheme(darkModeOverride = "dark") {
                    CompositionLocalProvider(LocalPageWallpaper provides wallpaper) {
                        Box(Modifier.fillMaxSize().background(Color(0xFF333333))) {
                            EmptyState("没有找到结果", "换个关键词再试试", compact = compact)
                        }
                    }
                }
            }
            try {
                return scene.render(0).use { it.encodeToData()!!.bytes }
            } finally {
                scene.close()
            }
        }
        val plain = draw(null)
        assertTrue(plain.contentEquals(draw(skin)))
        val covered = draw(system)
        assertFalse(plain.contentEquals(covered))
        assertTrue(covered.contentEquals(draw(custom)))
        assertTrue(draw(null, compact = true).contentEquals(draw(system, compact = true)))
    }

    @Test fun classicModeDoesNotAllocateCardBackdrop() {
        for (glass in listOf(false, true)) {
            var frost: Boolean? = null
            val scene = ImageComposeScene(100, 100, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    CompositionLocalProvider(LocalGlassStyle provides glass) {
                        PageWallpaperHost(PageWallpaper("", 0), frostCards = true) {
                            frost = LocalFrostedWallpaper.current != null
                        }
                    }
                }
            }
            try {
                scene.render(0).close()
                assertEquals(glass, frost)
            } finally {
                scene.close()
            }
        }
    }

    @Test fun artKeepsStatesTheSameSize() {
        assertEquals(118.dp, artWidth(aspect = 2f, compact = false))
        assertEquals(84.dp, artWidth(aspect = 1f, compact = false))
        assertTrue(artWidth(1f, compact = true) < artWidth(1f, compact = false))
    }

    @Test fun longToastsStayLonger() {
        assertEquals(2200L, toastDurationMs("已保存"))
        assertTrue(toastDurationMs("这条提示说得比较长，得多留一会儿才看得完") > 2200L)
        assertEquals(5000L, toastDurationMs("长".repeat(200)))
    }

    private fun render(name: String, dark: Boolean, content: @Composable () -> Unit): ByteArray {
        val scene = ImageComposeScene(780, 640, Density(2f)) {
            XJTUToolBoxTheme(darkModeOverride = if (dark) "dark" else "light") {
                Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) { content() }
            }
        }
        try {
            // 加载态等 150ms 才淡入，多走几帧
            var image: Image = scene.render(0)
            for (i in 1..40) image = scene.render(i * 16_000_000L)
            Thread.sleep(200)
            for (i in 41..80) image = scene.render(i * 16_000_000L)
            val png = image.encodeToData()!!.bytes
            System.getenv("COUI_SCENE_DIR")?.let { File(it, "$name.png").writeBytes(png) }
            return png
        } finally {
            scene.close()
        }
    }
}
