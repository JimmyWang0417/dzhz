package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class ScheduleWeekSwipeTest {
    @Test
    fun fixedWidthTabsKeepWeekSwipesAndWeekPickerWorking() = verifyScheduleTabs(wide = false)

    @Test
    fun tabletTabsStayInsideTheSchedulePane() = verifyScheduleTabs(wide = true)

    private fun verifyScheduleTabs(wide: Boolean) {
        val width = if (wide) 900 else 390
        val root = Files.createTempDirectory("schedule-week-swipe").toFile()
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = root
        Dispatchers.setMain(Dispatchers.Unconfined)
        val viewModels = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
        }
        val header = mutableStateOf<(@Composable () -> Unit)?>(null)
        var scene: ImageComposeScene? = null
        try {
            val host = scheduleFixtureHost(listOf(
                ScheduleChangeEvent("高等数学", "math", ScheduleChangeEvent.Kind.MOVED,
                    fromDay = 1, fromStartSection = 1, fromEndSection = 2, weeks = listOf(2), fromLocation = "北楼 201",
                    toDay = 1, toStartSection = 1, toEndSection = 2, toWeeks = listOf(2), toLocation = "南楼 308"),
            ))
            edt {
                scene = ImageComposeScene(width, 844, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = "light") {
                        CompositionLocalProvider(
                            LocalViewModelStoreOwner provides viewModels,
                            LocalLifecycleOwner provides lifecycle,
                            LocalIsWideLayout provides wide,
                        ) {
                            Column(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) {
                                header.value?.invoke()
                                Column(Modifier.weight(1f)) {
                                    ScheduleScreen(host, onBottomContentChange = { header.value = it })
                                }
                            }
                        }
                    }
                }
            }
            val preview = assertNotNull(scene)
            var frameTime = 0L
            fun renderFrames(afterFrame: () -> Unit = {}) = repeat(32) {
                edt {
                    frameTime += 16_000_000
                    preview.render(frameTime)
                }
                afterFrame()
            }
            fun nodes(): List<SemanticsNode> {
                var nodes = emptyList<SemanticsNode>()
                edt {
                    fun descend(node: SemanticsNode): List<SemanticsNode> =
                        listOf(node) + node.children.flatMap(::descend)
                    nodes = preview.semanticsOwners.flatMap { descend(it.rootSemanticsNode) }
                }
                return nodes
            }
            fun click(label: String, afterFrame: () -> Unit = {}) {
                val action = assertNotNull(nodes().firstNotNullOfOrNull { node ->
                    node.config.getOrNull(SemanticsActions.OnClick)?.action
                        ?.takeIf { node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }
                }, "找不到可点击的「$label」")
                edt { assertTrue(action()) }
                renderFrames(afterFrame)
            }
            fun drag(fromX: Float, toX: Float) {
                edt {
                    val start = frameTime / 1_000_000
                    preview.sendPointerEvent(PointerEventType.Press, Offset(fromX, 400f), timeMillis = start, type = PointerType.Touch)
                    for (step in 1..8) {
                        val x = fromX + (toX - fromX) * step / 8
                        preview.sendPointerEvent(PointerEventType.Move, Offset(x, 400f), timeMillis = start + step * 30, type = PointerType.Touch)
                    }
                    preview.sendPointerEvent(PointerEventType.Release, Offset(toX, 400f), timeMillis = start + 270, type = PointerType.Touch)
                    frameTime += 270_000_000
                }
                renderFrames()
            }
            fun textLabels() = nodes()
                .flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }
                .map { it.text }

            fun assertWeek(week: Int) {
                val labels = textLabels()
                assertEquals(listOf("第${week}周 ▾"), labels.filter { it.startsWith("第") && it.contains("周") })
            }

            fun tabEdges(): Pair<Float, Float> {
                val tabs = nodes().filter { node ->
                    node.boundsInRoot.top < 40f && node.config.getOrNull(SemanticsActions.OnClick) != null
                }
                val today = assertNotNull(tabs.firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "今日" }
                })
                val semester = assertNotNull(tabs.firstOrNull { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "学期" }
                })
                return today.boundsInRoot.left to semester.boundsInRoot.right
            }

            fun saveFrame(name: String) {
                if (wide) return
                edt {
                    val out = File("build/reports/layout/schedule-tabs-$name.png")
                    out.parentFile.mkdirs()
                    out.writeBytes(assertNotNull(preview.render(frameTime).encodeToData()).bytes)
                }
            }

            renderFrames()
            val initialEdges = tabEdges()
            if (wide) {
                assertTrue(initialEdges.second < width - 360f, "学期标签应位于右栏分隔线左侧")
            }
            val assertFixedWidth = { assertEquals(initialEdges, tabEdges()) }
            saveFrame("today")

            click("第1周", assertFixedWidth)
            assertWeek(1)
            assertFalse("全学期总览" in textLabels(), "进入周视图时选周菜单应保持关闭")
            assertFalse(nodes().any { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == "上一周" || it == "下一周" }
            })
            assertTrue("一周实验" in textLabels())
            drag(65f, 340f)
            assertWeek(1)
            drag(340f, 65f)
            assertWeek(2)
            assertTrue("二周实验" in textLabels())
            drag(65f, 340f)
            assertWeek(1)
            click("第1周 ▾")
            assertTrue("全学期总览" in textLabels())
            saveFrame("week-picker")
            click("2")
            assertWeek(2)
            assertFalse("全学期总览" in textLabels())
            saveFrame("week")

            click("学期", assertFixedWidth)
            saveFrame("semester")
            assertTrue(textLabels().any { it.contains("调课记录") })
            assertTrue(textLabels().any { it.contains("南楼 308") })
            assertFalse(textLabels().any { it.contains("北楼 201") })
            click("第2周", assertFixedWidth)
            assertFalse("全学期总览" in textLabels())
            click("今日", assertFixedWidth)
            edt { ScheduleChangeFocus.request(1374) }
            renderFrames()
            renderFrames()
            assertTrue(textLabels().any { it.contains("北楼 201") })
            assertTrue(textLabels().any { it.contains("南楼 308") })
            saveFrame("changes")
        } finally {
            edt {
                scene?.close()
                viewModels.viewModelStore.clear()
            }
            Dispatchers.resetMain()
            keyValueStoreRootOverride = previousRoot
            root.deleteRecursively()
        }
    }

    private fun edt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
}
