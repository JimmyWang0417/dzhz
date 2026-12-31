package com.xjtu.toolbox.agent

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import io.github.dzhz.ui.glass.GlassWindow
import io.github.dzhz.ui.theme.DzhzTheme
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import javax.swing.SwingUtilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class ChatLevelsTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() {
        awaitAgentDisk()
        Dispatchers.resetMain()
    }

    /** 卡片展开了，对话就要画出来：不能等界面碰巧重画才知道（语音开新对话时整页空白）。 */
    @Test fun panelKnowsItIsOpenWithoutBeingRedrawn() = runTest {
        val panel = PidaiPanelState()
        assertTrue(panel.agent.collapsed)
        panel.sheet.level.snapTo(1f)
        assertFalse(panel.agent.collapsed)
    }

    private object Saved : AgentSessionPersistence by AgentSessionPersistence.None {
        override fun pinned() = this
        override fun list() = listOf(AgentSession("a", "周末安排"))
        override fun load(id: String) = StoredConversation(listOf(StoredMessage("user", "周末有什么安排"), StoredMessage("assistant", "周六上午有实验")))
    }

    /** 从小岱主页点进对话，返回先回主页，对话还在；再返回才离开。 */
    // 在界面线程上跑：Compose 的延迟布局回调也在这条线程上，放在测试线程会同时改同一份布局数据，偶发失败
    @Test fun backGoesToTheHomeOfPidaiFirst() = SwingUtilities.invokeAndWait {
        var left = 0
        val dispatcher = NavigationEventDispatcher(onBackCompletedFallback = { left++ })
        val owner = object : NavigationEventDispatcherOwner { override val navigationEventDispatcher = dispatcher }
        val input = DirectNavigationEventInput().also(dispatcher::addInput)
        val host = object : AgentHost {
            override fun sessions() = Saved
            override fun loadConfig() = AgentConfig(apiKey = "k")
        }
        val vm = AgentViewModel(host)
        val scene = ImageComposeScene(400, 900, Density(1f)) {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                DzhzTheme(dark = false) { GlassWindow(glass = false) { AgentScreen(host, session = vm) } }
            }
        }
        var time = 0L
        // 写盘队列会在后台线程改会话列表，先等它做完再画
        fun run() { awaitAgentDisk(); repeat(60) { scene.render(time).close(); time += 16_000_000 } }
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        fun find(text: String, click: Boolean = false) = scene.semanticsOwners.flatMap { all(it.rootSemanticsNode) }.firstOrNull { n ->
            (!click || n.config.getOrNull(SemanticsActions.OnClick) != null) && n.config.getOrNull(SemanticsProperties.Text).orEmpty().any { text in it.text }
        }
        fun back() { input.backCompleted(); run() }
        try {
            run()
            assertNotNull(find("周末安排", click = true), "主页上没有「接着聊」").config[SemanticsActions.OnClick].action!!.invoke()
            run()
            assertNotNull(find("周六上午有实验"), "没进对话")
            back()
            assertNotNull(find("周末安排", click = true), "没回小岱主页")
            assertEquals(2, vm.messages.size, "对话被清掉了")
            assertEquals(0, left)
            back()
            assertEquals(1, left, "主页上再返回应当离开小岱")
        } finally { scene.close() }
    }
}
