package com.xjtu.toolbox.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.skin.SkinWallpaper
import com.xjtu.toolbox.ui.theme.SemanticColors
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import com.xjtu.toolbox.ui.theme.contrast
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

@OptIn(ExperimentalComposeUiApi::class)
class ExamCardLayoutTest {
    @Test
    fun countdownInkHasEnoughContrastWithoutAFrostSample() {
        val custom = PageWallpaper(image = "test", blur = SettingsStore.HOME_WALLPAPER_BLUR_HIDES_GLASS)
        SwingUtilities.invokeAndWait {
            // 浅色主题下最不利的是黑底，深色主题则是白底。
            for ((mode, background) in listOf("light" to Color.Black, "dark" to Color.White)) {
                for (days in listOf(2, 5)) {
                    val next = ExamCountdown.Next(ExamItem(courseName = "高等数学"), LocalDate(2026, 12, 20), days)
                    var ink = Color.Unspecified
                    val scene = ImageComposeScene(360, 72, Density(1f)) {
                        XJTUToolBoxTheme(darkModeOverride = mode) {
                            val colors = SemanticColors.current
                            ink = if (days <= 3) colors.danger.foreground else colors.info.foreground
                            CompositionLocalProvider(LocalGlassStyle provides true, LocalPageWallpaper provides custom) {
                                ExamCountdownBanner(next, Modifier.fillMaxSize().background(background))
                            }
                        }
                    }
                    try {
                        scene.render(0L).use { image ->
                            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bitmap ->
                                // 在横幅右侧留白处取叠完底色的实际像素。
                                val ratio = contrast(ink, Color(bitmap.getColor(350, 36)))
                                assertTrue(ratio >= 4.5f, "mode=$mode days=$days contrast=$ratio")
                            }
                        }
                    } finally {
                        scene.close()
                    }
                }
            }
        }
    }

    @Test
    fun countdownSamplesOnlyCustomWallpaperInGlassMode() {
        val next = ExamCountdown.Next(ExamItem(courseName = "高等数学"), LocalDate(2026, 12, 20), 2)
        val custom = PageWallpaper(image = "test", blur = 0, cardRefraction = true)
        SwingUtilities.invokeAndWait {
            for (mode in listOf("light", "dark")) {
                val skin = custom.copy(skin = SkinWallpaper(listOf(Color.White, Color.Black)))
                val backgrounds = listOf(custom, custom.copy(cardRefraction = false), custom.copy(system = true), skin, null)
                for (glass in listOf(false, true)) for (reduced in listOf(false, true)) for (wallpaper in backgrounds) {
                    var sampled = false
                    val scene = ImageComposeScene(360, 72, Density(1f)) {
                        XJTUToolBoxTheme(darkModeOverride = mode) {
                            val frost = rememberCanvasBackdrop { sampled = true }
                            CompositionLocalProvider(
                                LocalGlassStyle provides glass,
                                LocalReducedEffects provides reduced,
                                LocalPageWallpaper provides wallpaper,
                                LocalFrostedWallpaper provides frost,
                            ) { ExamCountdownBanner(next) }
                        }
                    }
                    try {
                        scene.render(0L).close()
                        assertEquals(
                            glass && wallpaper != null && !wallpaper.system && wallpaper.skin == null,
                            sampled,
                            "mode=$mode glass=$glass reduced=$reduced wallpaper=$wallpaper",
                        )
                    } finally {
                        scene.close()
                    }
                }
            }
        }
    }

    @Test
    fun classicCountdownOnlyAdaptsInkForUserWallpapers() {
        val custom = PageWallpaper(image = "test", blur = 0, cardRefraction = true)
        SwingUtilities.invokeAndWait {
            for (days in listOf(2, 5)) {
                val next = ExamCountdown.Next(ExamItem(courseName = "高等数学"), LocalDate(2026, 12, 20), days)
                fun render(wallpaper: PageWallpaper?): ByteArray {
                    val scene = ImageComposeScene(360, 72, Density(1f)) {
                        XJTUToolBoxTheme(darkModeOverride = "light") {
                            CompositionLocalProvider(LocalGlassStyle provides false, LocalPageWallpaper provides wallpaper) {
                                ExamCountdownBanner(next, Modifier.fillMaxSize().background(Color.White))
                            }
                        }
                    }
                    return try {
                        scene.render(0L).use { image -> requireNotNull(image.encodeToData()).use { it.bytes } }
                    } finally {
                        scene.close()
                    }
                }
                val plain = render(null)
                assertTrue(plain.contentEquals(render(custom.copy(skin = SkinWallpaper(listOf(Color.White, Color.Black))))))
                val adapted = render(custom)
                assertTrue(adapted.contentEquals(render(custom.copy(system = true))))
                assertTrue(!plain.contentEquals(adapted))
                // 经典模式只调整字色。右侧留白的背景与无壁纸时一致，标题改用黑色。
                fun pixels(bytes: ByteArray) = javax.imageio.ImageIO.read(bytes.inputStream())
                val image = pixels(adapted)
                assertEquals(pixels(plain).getRGB(350, 36), image.getRGB(350, 36))
                assertTrue((55..170).any { x -> (15..55).any { y -> image.getRGB(x, y) == 0xff000000.toInt() } })
            }
        }
    }

    @Test
    fun longCourseAndRoomWrapAtPhoneWidthInsteadOfHidingTheRoom() {
        val location = "创新港校区涵英楼一号教学楼东翼二层 2021 多媒体教室（请从东门进入）"
        val course = "电路与电子技术实验以及综合设计期末考试（闭卷）"
        val roomText = "考场 · $location"
        var failure: Throwable? = null
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(360, 440, Density(1f)) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    ExamCard(ExamItem(courseName = course, examDate = "2026-10-25", examTime = "14:00-16:00",
                        location = location, seatNumber = "32"), now = LocalDateTime(2026, 10, 21, 12, 0))
                }
            }
            try {
                val image = scene.render(0)
                val root = scene.semanticsOwners.first().rootSemanticsNode
                fun find(node: SemanticsNode, value: String): SemanticsNode? =
                    if (node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == value }) node
                    else node.children.firstNotNullOfOrNull { find(it, value) }
                val room = assertNotNull(find(root, roomText))
                val title = assertNotNull(find(root, course))
                assertTrue(room.boundsInRoot.height > 20, "长教室名应换行显示")
                assertTrue(title.boundsInRoot.height > 25, "长课程名应换行显示")
                assertTrue(room.boundsInRoot.bottom < 440, "考场应在卡片中完整可见")
                val out = File("build/reports/layout/exam-long-text.png")
                out.parentFile.mkdirs()
                out.writeBytes(assertNotNull(image.encodeToData()).bytes)
            } catch (error: Throwable) { failure = error }
            finally { scene.close() }
        }
        failure?.let { throw it }
    }
}
