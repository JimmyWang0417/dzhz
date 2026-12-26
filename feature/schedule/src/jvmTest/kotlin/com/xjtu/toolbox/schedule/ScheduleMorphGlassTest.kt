package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.Backdrop
import com.xjtu.toolbox.ui.components.LocalEnterAnimations
import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalPageWallpaper
import com.xjtu.toolbox.ui.components.PageSignal
import com.xjtu.toolbox.ui.components.PageWallpaper
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.overlay.LocalMorphSourceTracker
import com.xjtu.toolbox.ui.overlay.MorphAppearance
import com.xjtu.toolbox.ui.overlay.MorphSourceTracker
import com.xjtu.toolbox.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.overlay.OverlayLayer
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate

@OptIn(ExperimentalComposeUiApi::class)
class ScheduleMorphGlassTest {
    @Test fun timelineAndMorphSampleTheirOwnBounds() = checkSamples(timeline = true)
    @Test fun courseCellAndMorphSampleTheirOwnBounds() = checkSamples(timeline = false)

    private fun checkSamples(timeline: Boolean) {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this)
        }
        val tracker = MorphSourceTracker()
        val tapped = mutableStateOf<MorphAppearance?>(null)
        fun open() { tapped.value = tracker.tapping?.appearance as? MorphAppearance }
        val repaint = mutableIntStateOf(0)
        val samples = mutableListOf<Pair<Int, Int?>>()
        val frost = object : Backdrop {
            override val isCoordinatesDependent = true
            override fun DrawScope.drawBackdrop(
                density: Density,
                coordinates: LayoutCoordinates?,
                layerBlock: (GraphicsLayerScope.() -> Unit)?,
            ) {
                repaint.intValue
                samples += size.width.toInt() to coordinates?.size?.width
            }
        }
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(400, 440, Density(1f)) {
                XJTUToolBoxTheme {
                    OverlayHost {
                        CompositionLocalProvider(
                            LocalLifecycleOwner provides owner,
                            LocalPageVisible provides PageSignal.False,
                            LocalEnterAnimations provides PageSignal.False,
                            LocalUseSavedCourseColors provides false,
                            LocalGlassStyle provides true,
                            LocalPageWallpaper provides PageWallpaper("test", blur = 0, cardRefraction = false),
                            LocalFrostedWallpaper provides frost,
                        ) {
                            CompositionLocalProvider(LocalMorphSourceTracker provides tracker) {
                                if (timeline) {
                                    val course = CourseItem("数学", dayOfWeek = 1, startSection = 1, endSection = 2)
                                    TodayTimeline(listOf(course), emptyList(), LocalDate(2026, 4, 13), listOf("数学"), { open() })
                                } else {
                                    Box(Modifier.size(95.dp, 130.dp)) {
                                        CourseCell("数学", "东一", spanSections = 2, color = Color.Blue, onClick = ::open)
                                    }
                                }
                            }
                            // 模拟 MorphSheet 接管部分卡片：两份底同时可见，位置和尺寸各不相同。
                            tapped.value?.background?.let { background ->
                                OverlayLayer(interactive = false) {
                                    Box(Modifier.offset(y = 170.dp).size(350.dp, 120.dp), content = background)
                                }
                            }
                        }
                    }
                }
            }
            try {
                fun click(node: SemanticsNode): (() -> Boolean)? =
                    node.config.getOrNull(SemanticsActions.OnClick)?.action ?: node.children.firstNotNullOfOrNull(::click)
                scene.render(0L).close()
                val sourceWidth = samples.first().first
                assertTrue(assertNotNull(click(scene.semanticsOwners.first().rootSemanticsNode)).invoke())
                assertNotNull(tapped.value?.background)
                scene.render(16_000_000L).close()
                scene.render(32_000_000L).close()
                samples.clear()
                repaint.intValue++
                scene.render(48_000_000L).close()
                assertEquals(setOf(sourceWidth to sourceWidth, 350 to 350), samples.toSet())
            } finally {
                scene.close()
            }
        }
    }
}
