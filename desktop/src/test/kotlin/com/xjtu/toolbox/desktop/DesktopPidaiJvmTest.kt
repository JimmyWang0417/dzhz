package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.AgentViewModel
import com.xjtu.toolbox.agent.ChatterFacts
import com.xjtu.toolbox.agent.PidaiHideOrb
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveSignals
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellPidaiAccessory
import com.xjtu.toolbox.shell.ShellPidaiBarBubble
import com.xjtu.toolbox.shell.ShellPidaiHost
import com.xjtu.toolbox.shell.ShellPidaiSideBubble
import com.xjtu.toolbox.shell.ShellProactiveLoop
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.shell.rememberShellPidaiStage
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.calculateIsWideLayout
import io.github.dzhz.ui.glass.GlassWindow
import io.github.dzhz.ui.glass.live.DesktopGraphics
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import io.github.dzhz.ui.overlay.RoundDialog
import java.io.File
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 小岱在桌面窗口里的站位和手势：窄窗站底栏、宽窗站侧栏底下、栏上没有的页扒边，鼠标能点能拎。 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class DesktopPidaiJvmTest {
    @get:Rule
    val temp = TemporaryFolder()

    private class Window(private val width: Int, private val height: Int, glass: Boolean) {
        private val clock = StandardTestDispatcher()
        private var nanos = 0L
        private var last: Image? = null
        lateinit var stage: PidaiStage
        var target: ShellTarget by mutableStateOf(ShellTarget.App(AppRoute.Main))
        var dialog by mutableStateOf(false)
        var opened: AppRoute? = null
        var hide by mutableStateOf(false)
        var chat: @Composable () -> Unit = { Text("对话") }
        var signals = ProactiveSignals()
        private val source = object : ProactiveSource {
            override suspend fun signals() = this@Window.signals
            override fun facts() = ChatterFacts()
        }
        private val scene = ImageComposeScene(width, height, Density(1f), coroutineContext = clock) {
            XJTUToolBoxTheme {
                GlassWindow(glass) { CompositionLocalProvider(LocalIsWideLayout provides calculateIsWideLayout()) {
                    val nav = ShellNavState(tabs = desktopTabs(), target = target, onSelect = {})
                    stage = rememberShellPidaiStage(nav, source)
                    ShellProactiveLoop(stage, nav, source, null)
                    Box(Modifier.fillMaxSize()) {
                        AppShell(
                            nav = nav,
                            pageHost = ShellPageHost.CURRENT_ONLY,
                            glassStyle = glass,
                            bottomInset = 0.dp,
                            contentWindowInsets = WindowInsets(0),
                            barAccessory = { ShellPidaiAccessory(stage, nav, it, demo = false) {} },
                            barAnchor = stage.dockAnchor,
                            barBubble = { ShellPidaiBarBubble(stage, nav, it) { route -> opened = route } },
                            sideOverlay = { ShellPidaiSideBubble(stage, nav, it) { route -> opened = route } },
                            page = { _, _ ->
                                Text("当前页")
                                if (hide) PidaiHideOrb()
                            },
                        )
                        ShellPidaiHost(stage, nav, demo = false, open = {}) {
                            chat()
                            RoundDialog(show = dialog, title = "重命名对话", onDismissRequest = {}) { Text("弹窗里的字") }
                        }
                    }
                } }
            }
        }

        fun run(millis: Long) {
            repeat((millis / 16).toInt().coerceAtLeast(1)) {
                clock.scheduler.advanceTimeBy(16)
                clock.scheduler.runCurrent()
                nanos += 16_000_000
                last?.close()
                last = scene.render(nanos)
            }
        }

        fun mouse(type: PointerEventType, at: Offset, down: Boolean) {
            scene.sendPointerEvent(type, at, timeMillis = nanos / 1_000_000, type = PointerType.Mouse, buttons = PointerButtons(isPrimaryPressed = down))
            run(16)
        }

        fun click(at: Offset) {
            mouse(PointerEventType.Move, at, false)
            mouse(PointerEventType.Press, at, true)
            // 手稍微抖了一下，仍然是点
            mouse(PointerEventType.Move, at + Offset(1f, 1f), true)
            mouse(PointerEventType.Release, at + Offset(1f, 1f), false)
        }

        fun shows(label: String): Boolean {
            fun SemanticsNode.has(): Boolean = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == label } || children.any { it.has() }
            return scene.semanticsOwners.any { it.rootSemanticsNode.has() }
        }

        /** 画在窗口里的小岱此刻在哪；藏在卡片后面时不摆出来，为 null。 */
        fun figure(): Rect? {
            fun SemanticsNode.find(): Rect? = if (layoutInfo.isPlaced && config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it == "小岱助手" }) boundsInWindow else children.firstNotNullOfOrNull { it.find() }
            return scene.semanticsOwners.firstNotNullOfOrNull { it.rootSemanticsNode.find() }
        }

        fun says(text: String): Boolean {
            fun SemanticsNode.has(): Boolean = config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text } || children.any { it.has() }
            return scene.semanticsOwners.any { it.rootSemanticsNode.has() }
        }

        fun textBounds(text: String): Rect? {
            fun SemanticsNode.find(): Rect? = if (config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == text }) boundsInWindow else children.firstNotNullOfOrNull { it.find() }
            return scene.semanticsOwners.firstNotNullOfOrNull { it.rootSemanticsNode.find() }
        }

        fun shot(name: String) {
            val dir = File("build/pidai-preview").apply { mkdirs() }
            last?.encodeToData(EncodedImageFormat.PNG)?.let { File(dir, "$name.png").writeBytes(it.bytes) }
        }

        fun close() = scene.close()
    }

    private fun inWindow(width: Int, height: Int, glass: Boolean = false, block: Window.() -> Unit) {
        val previous = dataRootOverride
        val previousStore = keyValueStoreRootOverride
        dataRootOverride = temp.root
        keyValueStoreRootOverride = temp.newFolder()
        ProactiveBubbleHost.clear()
        DesktopGraphics.accelerated = glass
        try {
            SwingUtilities.invokeAndWait {
                val window = Window(width, height, glass)
                try {
                    window.run(600)
                    window.block()
                } finally {
                    window.close()
                }
            }
        } finally {
            DesktopGraphics.accelerated = false
            dataRootOverride = previous
            keyValueStoreRootOverride = previousStore
        }
    }

    private fun bar(stage: PidaiStage): Rect = checkNotNull(stage.barAnchor.boundsInWindow) { "栏上没有小岱" }
    private fun edge(stage: PidaiStage): Rect = checkNotNull(stage.edgeAnchor.boundsInWindow) { "屏幕边上没有小岱" }

    @Test
    fun `窄窗口站在底栏右边，点一下踩出输入框，点外面收回`() = inWindow(420, 860) {
        val dock = checkNotNull(stage.dockAnchor.boundsInWindow)
        assertTrue(bar(stage).center.x > 300f && bar(stage).bottom <= dock.top + 20f, "小岱 ${bar(stage)} 底栏 $dock")
        shot("bar")
        click(bar(stage).center)
        run(1200)
        assertTrue(stage.hover && shows("关闭"), "点了没打开输入框")
        shot("panel")
        dialog = true
        run(600)
        assertTrue(says("弹窗里的字"), "对话里的弹窗没画出来")
        dialog = false
        run(600)
        click(Offset(200f, 100f))
        run(1200)
        assertFalse(stage.hoverShown, "点外面没收回")
    }

    @Test
    fun `栏上没有的页扒在右边，鼠标拎起来甩到左边就待在左边`() = inWindow(420, 860) {
        target = ShellTarget.App(AppRoute.Library)
        run(1500)
        assertTrue(edge(stage).center.x > 380f, "没扒在右边：${edge(stage)}")
        shot("edge")
        val from = edge(stage).center - Offset(20f, 0f)
        mouse(PointerEventType.Move, from, false)
        mouse(PointerEventType.Press, from, true)
        for (i in 1..12) mouse(PointerEventType.Move, from + Offset(-20f * i, -8f * i), true)
        shot("carried")
        assertFalse(stage.hover, "拎着走不该打开对话")
        mouse(PointerEventType.Release, from + Offset(-240f, -96f), false)
        run(2500)
        assertTrue(edge(stage).center.x < 40f, "没落在左边：${edge(stage)}")
        target = ShellTarget.App(AppRoute.Main)
        run(1500)
        assertTrue(bar(stage).center.x > 300f, "回到栏上的页没站回去")
    }

    @Test
    fun `宽窗口从竖向胶囊旁探出来，子页只扒右边`() = inWindow(1100, 800) {
        val rail = bar(stage)
        assertTrue(rail.center.x < 130f && rail.center.y > 400f, "没从胶囊旁边探出来：$rail")
        shot("rail")
        target = ShellTarget.App(AppRoute.Library)
        run(1500)
        assertTrue(edge(stage).center.x > 1060f)
        val from = edge(stage).center - Offset(20f, 0f)
        mouse(PointerEventType.Press, from, true)
        for (i in 1..20) mouse(PointerEventType.Move, from + Offset(-45f * i, 0f), true)
        mouse(PointerEventType.Release, from + Offset(-900f, 0f), false)
        run(2500)
        assertTrue(edge(stage).center.x > 1060f, "左边是侧栏，不该扒过去：${edge(stage)}")
    }

    /** 气泡的节流看真实时间，读写的是这个测试自己的空存储，第一轮评估就会冒。 */
    private fun Window.bubble(text: String) {
        signals = ProactiveSignals(scheduleChange = text)
        run(4_000)
        assertTrue(says(text), "该提醒的没冒出来")
        assertEquals("schedule_change", ProactiveBubbleHost.message?.id)
    }

    @Test
    fun `调课的气泡冒在底栏小岱头顶，点开去日程`() = inWindow(420, 860) {
        bubble("高数换到主楼A-101")
        shot("bubble")
        val at = checkNotNull(textBounds("高数换到主楼A-101"))
        assertTrue(at.bottom <= bar(stage).top + 8f && at.right <= 420f, "气泡 $at 小岱 ${bar(stage)}")
        click(at.center)
        run(400)
        assertEquals(AppRoute.Schedule, opened)
        assertEquals(null, ProactiveBubbleHost.message)
    }

    /** 截图里玻璃是空的，属正常：这里用 CPU 画，材质着色器只有显卡会算。 */
    @Test
    fun `有显卡加速时站在玻璃底栏上，点一下踩出输入框`() = inWindow(420, 860, glass = true) {
        val dock = checkNotNull(stage.dockAnchor.boundsInWindow)
        val home = bar(stage)
        assertTrue(dock.width < 420f && home.right <= dock.right && home.bottom in dock.top - 8f..dock.top + 20f, "小岱 $home 底栏 $dock")
        shot("glass-bar")
        click(home.center)
        run(1200)
        assertTrue(stage.hover && shows("关闭"), "点了没打开输入框")
        shot("glass-panel")
    }

    @Test
    fun `玻璃底栏上的气泡冒在小岱头顶`() = inWindow(420, 860, glass = true) {
        bubble("高数换到主楼A-101")
        shot("glass-bubble")
        val at = checkNotNull(textBounds("高数换到主楼A-101"))
        assertTrue(at.bottom <= bar(stage).top + 8f && at.right <= 420f, "气泡 $at 小岱 ${bar(stage)}")
    }

    @Test
    fun `宽窗口的气泡冒在侧栏旁边，打开别的功能就收起`() = inWindow(1100, 800) {
        bubble("大物停课一次")
        shot("rail-bubble")
        val at = checkNotNull(textBounds("大物停课一次"))
        assertTrue(at.left >= bar(stage).right - 8f && at.top < bar(stage).bottom && at.bottom > bar(stage).top, "气泡 $at 小岱 ${bar(stage)}")
        target = ShellTarget.App(AppRoute.Library)
        run(200)
        assertEquals(null, ProactiveBubbleHost.message)
    }

    @Test
    fun `页面说不要小岱就整只不出来，输入框先收起、草稿留着，离开后回到原位`() = inWindow(420, 860) {
        val talk = AgentViewModel(AgentHost.None)
        chat = { AgentScreen(AgentHost.None, session = talk) }
        target = ShellTarget.App(AppRoute.Library)
        run(1500)
        val before = edge(stage)
        click(before.center - Offset(20f, 0f))
        run(1200)
        talk.draft = "帮我看看这周"
        run(200)
        assertEquals(null, talk.draft, "输入框没取走")

        hide = true
        run(1500)
        assertFalse(stage.hoverShown, "输入框没收起")
        assertEquals("帮我看看这周", talk.draft)
        assertFalse(shows("小岱助手"), "还在页面上")

        hide = false
        run(1500)
        assertEquals(before, edge(stage))
        target = ShellTarget.App(AppRoute.Main)
        val spoken = stage.panel.agent.closings
        hide = true
        run(800)
        assertFalse(shows("小岱助手"), "栏上那只还在")
        assertTrue(stage.panel.agent.closings > spoken, "还在识别的那句没作废，识别完会在这一页上弹开")
    }

    @Test
    fun `从通知打开别的页面时收起输入框，没发出去的话留着`() = inWindow(420, 860) {
        val talk = AgentViewModel(AgentHost.None)
        chat = { AgentScreen(AgentHost.None, session = talk) }
        target = ShellTarget.App(AppRoute.Library)
        run(1500)
        click(edge(stage).center - Offset(20f, 0f))
        run(1200)
        talk.draft = "帮我看看这周"
        run(200)
        assertEquals(null, talk.draft, "输入框没取走")

        stage.giveWay()
        run(1500)
        assertFalse(stage.hoverShown, "输入框没收起")
        assertEquals("帮我看看这周", talk.draft)
    }

    /** 一帧一帧地走：卡片还没长出来、或者已经淡掉时，小岱不能单独留在外面。 */
    private fun Window.runBehindCard(millis: Long) = repeat((millis / 16).toInt()) {
        run(16)
        if (stage.panel.sheet.open.value < 0.4f) assertEquals(null, figure(), "卡片开了 ${stage.panel.sheet.open.value}，小岱单独留在角落")
    }

    private fun Window.assertStandsOnCard() {
        val at = checkNotNull(figure()) { "小岱没出来" }
        assertTrue(kotlin.math.abs(at.bottom - stage.panel.sheet.top) < 24f, "没站在卡片上沿：$at，上沿 ${stage.panel.sheet.top}")
    }

    @Test
    fun `不放小岱的页上打开再收起，小岱从卡片后面出来、落回后面`() = inWindow(420, 860) {
        target = ShellTarget.App(AppRoute.Settings)
        run(800)
        assertTrue(stage.popUp())
        runBehindCard(1200)
        assertStandsOnCard()
        stage.hover = false
        runBehindCard(1200)
        assertFalse(stage.hoverShown, "没收完")

        // 刚打开就收起
        stage.hover = true
        runBehindCard(64)
        stage.hover = false
        runBehindCard(1200)
        assertFalse(stage.hoverShown, "没收完")

        // 收到一半又打开
        stage.hover = true
        runBehindCard(1200)
        stage.hover = false
        runBehindCard(96)
        stage.hover = true
        runBehindCard(1200)
        assertStandsOnCard()
    }

    @Test
    fun `还没跳到底下就收起，马上回到边上`() = inWindow(420, 860) {
        target = ShellTarget.App(AppRoute.Library)
        run(1500)
        val before = edge(stage)
        stage.hover = true
        run(64)
        stage.hover = false
        run(64)
        assertFalse(stage.hoverShown, "卡片已经没了，边上那只还藏着")
        assertEquals(before, edge(stage))
    }

    @Test
    fun `页面说不要小岱时弹不出输入框`() = inWindow(420, 860) {
        target = ShellTarget.App(AppRoute.Library)
        hide = true
        run(800)
        assertFalse(stage.popUp())
        run(200)
        assertFalse(stage.hoverShown)
    }

    @Test
    fun `设置和小游戏里不放小岱`() = inWindow(420, 860) {
        for (route in listOf(AppRoute.Settings, AppRoute.Games, AppRoute.Agent)) {
            target = ShellTarget.App(route)
            run(800)
            assertEquals(false, shows("小岱助手"), "${route.id} 里还有小岱")
        }
    }
}
