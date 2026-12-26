package com.xjtu.toolbox.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import org.jetbrains.skia.Bitmap

@OptIn(ExperimentalComposeUiApi::class)
class WeekGridGlassTest {
    private val custom = PageWallpaper(image = "test", blur = 0)

    @Test
    fun classicCourseCellKeepsOneFlatFillEvenIfSamplingIsAvailable() {
        SwingUtilities.invokeAndWait {
            fun render(wallpaper: PageWallpaper?, glass: Boolean, reduced: Boolean = false): ByteArray {
                var sampled = false
                val scene = ImageComposeScene(112, 136, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = "dark") {
                        val frost = rememberCanvasBackdrop { sampled = true }
                        CompositionLocalProvider(
                            LocalGlassStyle provides glass,
                            LocalReducedEffects provides reduced,
                            LocalPageWallpaper provides wallpaper,
                            LocalFrostedWallpaper provides frost,
                        ) {
                            Box(Modifier.fillMaxSize().background(Color.Gray)) {
                                CourseCell("高等数学", "主楼", spanSections = 2, color = Color(0xFF408377))
                            }
                        }
                    }
                }
                return try {
                    scene.render(0L).use { image ->
                        assertEquals(glass && wallpaper == custom, sampled, "glass=$glass wallpaper=$wallpaper reduced=$reduced")
                        requireNotNull(image.encodeToData()).use { it.bytes }
                    }
                } finally {
                    scene.close()
                }
            }
            val flat = render(null, glass = false)
            val skin = custom.copy(skin = SkinWallpaper(listOf(Color.White, Color.Black)))
            for (wallpaper in listOf(custom, custom.copy(system = true), skin)) {
                assertContentEquals(flat, render(wallpaper, glass = false))
            }
            assertContentEquals(flat, render(skin, glass = true))
            render(custom, glass = true)
            render(custom, glass = true, reduced = true)
        }
    }

    @Test
    fun gridLabelsFriendCoursesAndBothAllDayLanesStayReadableOnWallpaper() {
        val dates = (13..19).map { LocalDate(2026, 4, it) }
        val exam = ExamSchedule.ALL_DAY_EXAM_PREFIX + "英语"
        val events = dates.take(3).associateWith { listOf("读书会", exam, "作业") }
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        SwingUtilities.invokeAndWait {
            val modes = listOf("dark" to Color(0xFF474869), "light" to Color(0xFFC0BBB4))
            for ((mode, wallpaper) in modes) for (glass in listOf(false, true)) {
                val scene = ImageComposeScene(896, 620, Density(2f)) {
                    XJTUToolBoxTheme(darkModeOverride = mode) {
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides owner,
                            LocalUseSavedCourseColors provides false,
                            LocalGlassStyle provides glass,
                            LocalPageWallpaper provides custom,
                        ) {
                            Box(Modifier.fillMaxSize().background(wallpaper)) {
                                ScheduleGrid(emptyList(), emptyList(), weekDates = dates, allDayEvents = events,
                                    overlaySlots = listOf(CourseItem("物理", location = "东楼", dayOfWeek = 2,
                                        startSection = 1, endSection = 2)),
                                    holidayNames = mapOf(dates.last() to "校庆"))
                            }
                        }
                    }
                }
                try {
                    scene.render(0L).use { image ->
                        val root = scene.semanticsOwners.first().rootSemanticsNode
                        fun find(node: SemanticsNode, label: String): SemanticsNode? =
                            if (node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }) node
                            else node.children.firstNotNullOfOrNull { find(it, label) }
                        Bitmap.makeFromImage(image).use { bitmap ->
                            // 每段文字的范围内背景是纯色，取最亮和最暗像素，避开字形抗锯齿的过渡色。
                            for (label in listOf("4/13", "校庆", "全天", "读书会", exam, "+1", "08:00", "物理", "东楼")) {
                                val bounds = assertNotNull(find(root, label), label).boundsInRoot
                                var darkest = Color.White
                                var lightest = Color.Black
                                for (y in bounds.top.toInt() until bounds.bottom.toInt()) {
                                    for (x in bounds.left.toInt() until bounds.right.toInt()) {
                                        val color = Color(bitmap.getColor(x, y))
                                        if (color.luminance() < darkest.luminance()) darkest = color
                                        if (color.luminance() > lightest.luminance()) lightest = color
                                    }
                                }
                                val ratio = contrast(darkest, lightest)
                                assertTrue(ratio >= 4.5f, "$mode glass=$glass $label contrast=$ratio")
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
