package com.xjtu.toolbox.schedule

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.Density
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop
import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.skin.SkinWallpaper
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import com.xjtu.toolbox.ui.theme.contrast
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import top.yukonga.miuix.kmp.theme.MiuixTheme

@OptIn(ExperimentalComposeUiApi::class)
class ScheduleForegroundTest {
    private val custom = PageWallpaper(image = "test", blur = 0)
    private val system = custom.copy(system = true)
    private val skin = custom.copy(skin = SkinWallpaper(listOf(Color.White, Color.Black)))

    @Test
    fun onlyUrgentSemesterExamsSampleTheWallpaper() {
        val now = LocalDateTime(2026, 4, 13, 9, 0)
        SwingUtilities.invokeAndWait {
            fun check(date: String, onPage: Boolean, glass: Boolean, expected: Boolean) {
                var sampled = false
                val exam = ExamItem("线性代数", examDate = date, examTime = "14:00-16:00", seatNumber = "12")
                val data = sortExamsForList(listOf(exam), now)
                val scene = ImageComposeScene(360, 300, Density(1f)) {
                    XJTUToolBoxTheme {
                        val frost = rememberCanvasBackdrop { sampled = true }
                        CompositionLocalProvider(
                            LocalGlassStyle provides glass,
                            LocalPageWallpaper provides custom,
                            LocalFrostedWallpaper provides frost,
                        ) {
                            LazyColumn {
                                examListItems(data, endedExpanded = true, onToggleEnded = {}, now = now, onSchedulePage = onPage)
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    assertEquals(expected, sampled, "date=$date page=$onPage glass=$glass")
                } finally {
                    scene.close()
                }
            }
            for (date in listOf("2026-04-13", "2026-04-15")) {
                check(date, onPage = true, glass = true, expected = true)
                check(date, onPage = true, glass = false, expected = false)
                check(date, onPage = false, glass = true, expected = false)
            }
            for (date in listOf("2026-04-12", "2026-04-27", "")) {
                check(date, onPage = true, glass = true, expected = false)
            }
        }
    }

    @Test
    fun pageLabelsAndBannerFallbackRespectWallpaperAndGlassSettings() {
        SwingUtilities.invokeAndWait {
            for ((mode, background) in listOf("light" to Color.Black, "dark" to Color.White)) {
                val scene = ImageComposeScene(160, 90, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = mode) {
                        val colors = MiuixTheme.colorScheme
                        val tint = colors.primary.copy(alpha = 0.08f)
                        val summary = colors.onSurfaceVariantSummary
                        val frost = rememberCanvasBackdrop {}
                        for (wallpaper in listOf(custom, system, skin, null)) {
                            for (glass in listOf(true, false)) {
                                CompositionLocalProvider(
                                    LocalGlassStyle provides glass,
                                    LocalPageWallpaper provides wallpaper,
                                    LocalReducedEffects provides true,
                                    LocalFrostedWallpaper provides null,
                                ) {
                                    val userWallpaper = wallpaper == custom || wallpaper == system
                                    val ink = if (mode == "dark") Color.White else Color.Black
                                    assertEquals(if (userWallpaper) ink else summary, schedulePageInk(summary))
                                    if (glass && userWallpaper) {
                                        val shown = scheduleBannerTint(tint).compositeOver(background)
                                        assertTrue(contrast(colors.onSurface, shown) >= 4.5f)
                                    } else {
                                        assertEquals(tint, scheduleBannerTint(tint))
                                    }
                                    // 有自定义壁纸采样底或系统壁纸柔光底时，不再叠第二层主题底色。
                                    CompositionLocalProvider(
                                        LocalReducedEffects provides false,
                                        LocalFrostedWallpaper provides if (wallpaper == custom) frost else null,
                                    ) {
                                        assertEquals(tint, scheduleBannerTint(tint))
                                    }
                                }
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                } finally {
                    scene.close()
                }
            }
        }
    }
}
