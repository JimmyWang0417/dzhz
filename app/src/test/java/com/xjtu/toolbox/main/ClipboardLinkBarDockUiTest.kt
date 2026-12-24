package com.xjtu.toolbox.main

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.PidaiDetent
import com.xjtu.toolbox.agent.PidaiInputPanel
import com.xjtu.toolbox.agent.PidaiPanelState
import com.xjtu.toolbox.agent.PidaiPanelSheet
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.browser.ClipboardSchoolLink
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.BottomDock
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.components.PidaiPanel
import com.xjtu.toolbox.ui.components.reportBottomDock
import kotlin.math.roundToInt
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * #1131 行内评论回归（离屏渲染 + 真实触摸）：
 * 1. 小岱页（真实 [AgentScreen] 对话）与半屏小岱（真实 [PidaiInputPanel] + [PidaiPanelSheet]）里，
 *    底部消息条抬到输入栏上方，不压住输入框与发送键，消息条自己和输入栏都还点得到；
 * 2. 横滑时消息条的底板跟着手势一起走：拖到一半时原来的位置上不再留一块空底板。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class ClipboardLinkBarDockUiTest {
    @get:Rule val compose = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val clipboard: ClipboardManager get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
    private val expectedText = "剪贴板校园链接：jwxt.xjtu.edu.cn…"
    private val barDescription = "打开剪贴板里的校园链接：$expectedText"
    private var opened = mutableListOf<String>()

    @Before fun reset() {
        // 真实的 AgentScreen / 设置页会读 KeyValueStore：Robolectric 下要先接上 Application
        initAndroidPlatform(app)
        opened = mutableListOf()
        ProactiveBubbleHost.clear()
        ProactiveBubbleHost.autoSuppressed = false
        ClipboardLinkBar.clear()
        ClipboardSchoolLink.setEnabled(app, false)
        ClipboardSchoolLink.clearSuppressed()
        app.getSharedPreferences("school_link_clipboard", Context.MODE_PRIVATE).edit().clear().commit()
        ClipboardSchoolLink.load(app)
        clipboard.setPrimaryClip(ClipData.newPlainText("test", link))
    }

    @After fun cleanup() {
        ProactiveBubbleHost.clear()
        ProactiveBubbleHost.autoSuppressed = false
        ClipboardLinkBar.clear()
        ClipboardSchoolLink.clearSuppressed()
    }

    private fun pump(rounds: Int = 8) {
        repeat(rounds) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            Thread.sleep(15)
        }
    }

    private fun pumpUntil(timeoutMs: Long = 10_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(15)
        }
        assertTrue("等待超时：bar=${ClipboardLinkBar.target}", condition())
    }

    private fun boundsOf(description: String): IntRect {
        val b = compose.onNodeWithContentDescription(description).getUnclippedBoundsInRoot()
        return IntRect(b.left.value.roundToInt(), b.top.value.roundToInt(), b.right.value.roundToInt(), b.bottom.value.roundToInt())
    }

    /** 语义节点在根里的像素边界（渲染位图的坐标）。 */
    private fun pixelBoundsOf(description: String): IntRect {
        val r = compose.onNodeWithContentDescription(description).fetchSemanticsNode().boundsInRoot
        return IntRect(r.left.roundToInt(), r.top.roundToInt(), r.right.roundToInt(), r.bottom.roundToInt())
    }

    /** 等消息条冒出来并演完进场动画。 */
    private fun waitForBar() {
        pump()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        pumpUntil { ClipboardLinkBar.target != null }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
    }

    /** 小岱页：真实的对话页贴底显示输入区，消息条抬到输入栏（含发送键）上方。 */
    @Test fun onPidaiTab_barLiftsAboveTheConversationComposerAndBothStayClickable() {
        var windowToken: Any? = null
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    val windowInfo = LocalWindowInfo.current
                    SideEffect { windowToken = windowInfo }
                    Box(Modifier.fillMaxSize()) {
                        AgentScreen(host = AgentHost.None)
                        ClipboardLinkWatcher(bubbleSlotReady = { false })
                        ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                    }
                }
            }
        }
        waitForBar()
        val bar = pixelBoundsOf(barDescription)
        // 输入栏确实登记了：消息条按它的顶边让位
        assertNotNull("对话输入区应登记到 BottomDock", BottomDock.topIn(windowToken))
        // 「发送」这个描述在整棵树里不止一个（欢迎页的小岱形象里也有），只取落在底部的那个输入栏按钮
        val sends = compose.onAllNodesWithContentDescription("发送")
        val nodes = sends.fetchSemanticsNodes()
        val bottomIndex = nodes.indexOfFirst { it.boundsInRoot.bottom > 1400f }
        assertTrue("底部输入栏应有一个发送键：$nodes", bottomIndex >= 0 && nodes.count { it.boundsInRoot.bottom > 1400f } == 1)
        val send = nodes[bottomIndex].boundsInRoot
        assertTrue("消息条应抬到发送键上方：bar=$bar send=$send", bar.bottom <= send.top)
        assertTrue("消息条应仍在屏幕内：bar=$bar", bar.top >= 0)
        compose.onNodeWithText(expectedText).assertIsDisplayed()

        // 点发送键（输入框空着，不会发出去）不该误触上面的消息条
        sends[bottomIndex].performTouchInput { click(center) }
        pump()
        assertTrue("点发送键不该打开链接", opened.isEmpty())
        assertEquals(link, ClipboardLinkBar.target)

        // 抬起来以后消息条自己照样点得到
        compose.onNodeWithContentDescription(barDescription).performTouchInput { click(center) }
        pump()
        assertEquals(listOf(link), opened)
        assertNull(ClipboardLinkBar.target)
    }

    /** 半屏小岱（面板先出来）：真实的半屏面板 + 底部输入栏，消息条抬到整块输入栏上方，发送键能点。 */
    @Test fun onHalfScreenPidaiPanel_barLiftsAboveThePanelInputAndSubmitStillWorks() {
        val chatted = mutableListOf<String?>()
        val panel = PidaiPanel(title = "通知盘点", ask = "帮我看看这些") { _ -> Text("通知盘点正文") }
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    Box(Modifier.fillMaxSize()) {
                        PidaiInputPanel(
                            state = remember { PidaiPanelState() },
                            visible = true,
                            dock = { null },
                            figureOrigin = { null },
                            figure = {},
                            still = true,
                            floor = PidaiDetent.SHEET,
                            onDismiss = {},
                        ) {
                            PidaiPanelSheet(panel = panel, onClose = {}, onChat = { chatted += it })
                        }
                        ClipboardLinkWatcher(bubbleSlotReady = { false })
                        ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(600)
        waitForBar()
        val bar = boundsOf(barDescription)
        val submit = boundsOf("发给小岱")
        assertTrue("消息条应抬到面板输入栏的发送键上方：bar=$bar submit=$submit", bar.bottom <= submit.top)
        assertTrue("消息条仍应显示在屏幕内：bar=$bar", bar.top >= 0)
        compose.onNodeWithText(expectedText).assertIsDisplayed()

        // 发送键没被消息条挡住：输入一句话后点发送键，回调拿到这句话（不会落到消息条上打开链接）
        compose.onNode(hasSetTextAction()).performTextInput("你好")
        pump()
        compose.onNodeWithContentDescription("发给小岱").performTouchInput { click(center) }
        pump()
        assertEquals(listOf<String?>("你好"), chatted)
        assertTrue("点发送键不该误触消息条打开链接", opened.isEmpty())
        assertEquals(link, ClipboardLinkBar.target)

        // 消息条自己仍然点得到
        compose.onNodeWithContentDescription(barDescription).performTouchInput { click(center) }
        pump()
        assertEquals(listOf(link), opened)
        assertNull(ClipboardLinkBar.target)
    }

    /** 横滑时底板跟着走：按住拖到一半，原位置不再有消息条的底色，露出下面的页面背景。 */
    @Test fun draggingTheBarMovesItsPlateWithTheGesture() {
        val pageColor = Color(0xFF00AA00)
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    Box(Modifier.fillMaxSize().background(pageColor)) {
                        ClipboardLinkWatcher(bubbleSlotReady = { false })
                        ClipboardLinkBarHost(onOpen = {})
                    }
                }
            }
        }
        waitForBar()
        val bar = pixelBoundsOf(barDescription)
        val root = compose.onRoot()
        val before = root.captureToImage().asAndroidBitmap()
        val page = pageColor.toArgb()
        val dragDistancePx = with(compose.density) { 160.dp.toPx() }
        val dragDistance = dragDistancePx.toInt()
        // 右上角内侧（圆角以内、文字与图标以外的纯底色处）是消息条底板
        val probeX = bar.right - 24
        val probeY = bar.top + 12
        val plate = before.getPixel(probeX, probeY)
        assertTrue("取样点应落在消息条底板上而不是页面背景上", plate != page)

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithContentDescription(barDescription).performTouchInput {
                down(center)
                moveBy(Offset(-dragDistancePx, 0f))
            }
            compose.mainClock.advanceTimeBy(64)
            val during = root.captureToImage().asAndroidBitmap()
            // 底板随手指左移了 160dp：原位置（消息条最右边那块）已经露出页面背景
            assertEquals("拖动中原来的位置上不该还留着消息条底板", page, during.getPixel(probeX, probeY))
            // 整条消息条确实在动：向左移过的地方仍能看到（半透明渐隐后的）底板，不是整块消失
            val movedX = probeX - dragDistance
            assertTrue("拖动中底板应跟着移到左侧", during.getPixel(movedX, probeY) != page)
        } finally {
            compose.onNodeWithContentDescription(barDescription).performTouchInput { up() }
            compose.mainClock.autoAdvance = true
            compose.mainClock.advanceTimeBy(800)
            compose.waitForIdle()
        }
        assertNull("滑过阈值松手后收起", ClipboardLinkBar.target)
        assertTrue("横滑不会打开链接", opened.isEmpty())
    }

    /** 审核 #1131 四轮：输入区被完全裁剪出窗口（bounds 为空）时撤销登记，不能把 Rect.Zero 的 top=0 当成有效顶边。 */
    @Test fun clippedOutDockIsNotReportedAtTheTopOfTheWindow() {
        var windowToken: Any? = null
        val topPx = with(compose.density) { 420.dp.roundToPx() }
        val offset = mutableStateOf(0)
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    val windowInfo = LocalWindowInfo.current
                    SideEffect { windowToken = windowInfo }
                    // 容器把整块输入区裁在窗口之外：往下移超过窗口高度后节点完全不可见
                    Box(Modifier.fillMaxSize().clipToBounds()) {
                        Box(Modifier.fillMaxWidth().padding(top = 420.dp).offset { IntOffset(0, offset.value) }) {
                            Box(Modifier.fillMaxWidth().height(80.dp).reportBottomDock())
                        }
                    }
                }
            }
        }
        pump()
        assertEquals("输入区可见时登记它的顶边", topPx, BottomDock.topIn(windowToken))
        // 把它整个移出窗口（往下移超过窗口高度）：bounds 为空 → 撤销登记，topIn 不应变成 0
        compose.runOnIdle { offset.value = 10_000 }
        pump()
        assertNull("完全裁剪后不该再登记（更不能报成 0）", BottomDock.topIn(windowToken))
        // 重新移回窗口内：重新登记真实的顶边
        compose.runOnIdle { offset.value = 0 }
        pump()
        assertEquals("重新可见后按真实顶边登记", topPx, BottomDock.topIn(windowToken))
    }
}
