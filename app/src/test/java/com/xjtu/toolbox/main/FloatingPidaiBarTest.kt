package com.xjtu.toolbox.main

import com.xjtu.toolbox.ui.overlay.elementAnchor
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.shell.BarBubbleSlot
import com.xjtu.toolbox.shell.FloatingBottomBar
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTabs
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.agent.PERCH_BOX
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.basic.NavigationBarDefaults
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w700dp-h1100dp")
@LooperMode(LooperMode.Mode.PAUSED)
class FloatingPidaiBarTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun tabletPillCarriesPidaiOnTopAndAnchorsTheBubble() {
        val tabs = ShellTabs(listOf("首页", "日程", "学辅", "我的").map { label ->
            ShellTab(label, label, Icons.Default.Home, ShellTarget.Custom(label))
        })
        var taps = 0
        var shift by mutableIntStateOf(0)
        compose.setContent {
            MiuixTheme {
                val stage = rememberPidaiStage(top = { null }, tabTitle = { null })
                var fallback by remember { mutableStateOf<Rect?>(null) }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
                    FloatingBottomBar(
                        nav = ShellNavState(tabs, tabs.first.target, {}),
                        colors = NavigationBarDefaults.navigationBarItemColors(),
                        offsetY = 0.dp,
                        bubble = { BarBubbleSlot(anchorX = (stage.barAnchor.boundsInWindow ?: fallback)?.center?.x) { BasicText("主动提醒") } },
                        accessory = { form ->
                            assertEquals(ShellBarAccessoryForm.FLOATING, form)
                            Box(
                                Modifier.size(PERCH_BOX)
                                    .offset { IntOffset(shift, 0) }
                                    // 和正式代码一样：位置由底栏那只小岱的元素锚点报告
                                    .elementAnchor(stage.barAnchor)
                                    .onGloballyPositioned { fallback = it.boundsInRoot() }
                                    .clickable { taps++ }
                                    .semantics { contentDescription = "小岱助手" },
                            )
                        },
                    )
                }
            }
        }

        val orb = compose.onNodeWithContentDescription("小岱助手").assertIsDisplayed()
        val button = orb.getUnclippedBoundsInRoot()
        val lastTab = compose.onNodeWithContentDescription("我的").getUnclippedBoundsInRoot()
        val bubble = compose.onNodeWithText("主动提醒").getUnclippedBoundsInRoot()

        // 只留胶囊自己的上内边距那点缝；不挡住任何一格
        val gap = lastTab.top - button.bottom
        assertTrue("小岱站在胶囊上沿，离最后一格 $gap", gap in 0.dp..16.dp)
        assertTrue("小岱在胶囊右端以内", button.right <= lastTab.right + 24.dp)
        assertTrue("气泡在小岱头顶上，不盖住它", bubble.bottom <= button.top + 8.dp)
        assertTrue("气泡对准小岱", abs((bubble.left + bubble.right - button.left - button.right).value) <= 4f)
        orb.performTouchInput { click(center) }
        compose.runOnIdle { assertEquals(1, taps) }

        compose.runOnIdle { shift = 24 }
        val movedButton = orb.getUnclippedBoundsInRoot()
        val movedBubble = compose.onNodeWithText("主动提醒").getUnclippedBoundsInRoot()
        assertTrue("小岱的位置确实变化", movedButton.left > button.left)
        assertTrue("气泡跟随小岱移动", abs((movedBubble.left + movedBubble.right - movedButton.left - movedButton.right).value) <= 4f)
    }
}
