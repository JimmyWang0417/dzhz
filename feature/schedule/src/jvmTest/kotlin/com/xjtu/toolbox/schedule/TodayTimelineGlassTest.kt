package com.xjtu.toolbox.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.xjtu.toolbox.ui.components.LocalEnterAnimations
import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.PageSignal
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.skin.SkinWallpaper
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import com.xjtu.toolbox.ui.theme.contrast
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalComposeUiApi::class)
class TodayTimelineGlassTest {
    private val custom = PageWallpaper(image = "test", blur = 0, cardRefraction = true)
    private val system = custom.copy(system = true)
    private val skin = custom.copy(skin = SkinWallpaper(listOf(Color.White, Color.Black)))

    @Test
    fun onlyCustomGlassSamplesTheWallpaperForBothCourseAndUpcomingHomework() {
        val today = LocalDate(2026, 12, 21)
        val course = CourseItem("高等数学", location = "主楼 101", weekBits = "1",
            dayOfWeek = today.dayOfWeek.ordinal + 1, startSection = 1, endSection = 2)
        val homework = UpcomingItem(UpcomingKind.HOMEWORK, "课程作业", "明天截止", Instant.parse("2026-12-22T10:00:00Z"))
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        SwingUtilities.invokeAndWait {
            fun check(glass: Boolean, wallpaper: PageWallpaper?, reduced: Boolean = false, expected: Int = 0) {
                // 课程卡左边有时刻列，作业卡占满整行。按宽度去重，避免重复绘制被算成两张卡。
                val widths = mutableSetOf<Float>()
                val scene = ImageComposeScene(360, 480, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = "light") {
                        val frost = rememberCanvasBackdrop { widths += size.width }
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides owner,
                            LocalPageVisible provides PageSignal.False,
                            LocalEnterAnimations provides PageSignal.False,
                            LocalUseSavedCourseColors provides false,
                            LocalGlassStyle provides glass,
                            LocalReducedEffects provides reduced,
                            LocalPageWallpaper provides wallpaper,
                            LocalFrostedWallpaper provides frost,
                        ) {
                            if (!glass || wallpaper == null || wallpaper.skin != null) {
                                val tint = Color.Blue.copy(alpha = 0.10f)
                                val plain = todayCardStyle(tint, Color.Blue)
                                assertNull(plain.backing)
                                assertEquals(tint, plain.color)
                                val userWallpaper = wallpaper != null && wallpaper.skin == null
                                assertEquals(if (userWallpaper) Color.Black else Color.Blue, plain.subtitle)
                                assertEquals(if (userWallpaper) 0.88f else 0.45f, plain.textAlpha(past = true))
                                val faded = Color.Gray.copy(alpha = 0.45f)
                                assertEquals(if (userWallpaper) Color.Black else faded, schedulePageInk(faded))
                            }
                            TodayTimeline(
                                listOf(course), emptyList(), today, listOf(course.courseName), {},
                                upcoming = listOf(homework),
                            )
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    assertEquals(expected, widths.size, "glass=$glass wallpaper=$wallpaper reduced=$reduced widths=$widths")
                } finally {
                    scene.close()
                }
            }
            check(false, custom)
            check(false, system)
            check(false, skin)
            check(false, null)
            check(true, null)
            check(true, system)
            check(true, skin)
            check(true, custom, expected = 2)
            check(true, custom.copy(cardRefraction = false), reduced = true, expected = 2)
        }
    }

    @Test
    fun homeworkAndCourseTextStayReadableWithoutAFrostSample() {
        SwingUtilities.invokeAndWait {
            for ((mode, background) in listOf("light" to Color.Black, "dark" to Color.White)) {
                for (wallpaper in listOf(custom, system)) for (reduced in listOf(false, true)) {
                    val inks = mutableListOf<List<Color>>()
                    val scene = ImageComposeScene(360, 144, Density(1f)) {
                        XJTUToolBoxTheme(darkModeOverride = mode) {
                            CompositionLocalProvider(
                                LocalGlassStyle provides true,
                                LocalPageWallpaper provides wallpaper,
                                LocalReducedEffects provides reduced,
                                LocalFrostedWallpaper provides null,
                            ) {
                                val colors = MiuixTheme.colorScheme
                                // 左栏时间没有卡底。复现蓝底壁纸上的深绿开课时间，结束时间原本使用次要字色。
                                val wall = if (mode == "dark") Color(0xFF2D5476) else Color(0xFFD6E4EE)
                                val accent = Color(0xFF00695C)
                                for (past in listOf(false, true)) for (plain in listOf(accent, colors.onSurfaceVariantSummary)) {
                                    val time = schedulePageInk(plain.copy(alpha = if (past) 0.45f else 1f))
                                    assertEquals(if (mode == "dark") Color.White else Color.Black, time)
                                    assertTrue(contrast(time.compositeOver(wall), wall) >= 4.5f, "mode=$mode past=$past time=$time")
                                }
                                @Composable
                                fun sample(tint: Color, subtitle: Color, past: Boolean = false, progress: Color = Color.Transparent) {
                                    val style = todayCardStyle(tint, subtitle)
                                    inks += listOf(colors.onSurface, style.subtitle).map { it.copy(alpha = style.textAlpha(past)) }
                                    Box(Modifier.fillMaxWidth().height(48.dp).background(background)
                                        .then(style.backing ?: Modifier).background(style.color).background(progress))
                                }
                                Column {
                                    inks.clear()
                                    // 作业、已过课程、进行中课程。自选课色和进度条都取对文字最不利的颜色。
                                    sample(colors.primary.copy(alpha = 0.10f), colors.primary)
                                    sample(background.copy(alpha = 0.12f * 0.45f), colors.onSurfaceVariantSummary, past = true)
                                    sample(background.copy(alpha = 0.12f), colors.onSurfaceVariantSummary,
                                        progress = background.copy(alpha = 0.14f))
                                }
                            }
                        }
                    }
                    try {
                        scene.render(0L).use { image ->
                            org.jetbrains.skia.Bitmap.makeFromImage(image).use { bitmap ->
                                assertEquals(3, inks.size)
                                inks.forEachIndexed { index, text ->
                                    val fill = Color(bitmap.getColor(180, index * 48 + 24))
                                    val ratios = text.map { contrast(it.compositeOver(fill), fill) }
                                    assertTrue(ratios.min() >= 4.5f,
                                        "mode=$mode wallpaper=$wallpaper reduced=$reduced row=$index ratios=$ratios")
                                }
                            }
                        }
                    } finally {
                        scene.close()
                    }
                }
            }
        }
    }
}
