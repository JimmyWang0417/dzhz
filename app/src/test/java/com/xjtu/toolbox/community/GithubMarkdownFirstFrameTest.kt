package com.xjtu.toolbox.community

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.markdown.GithubMarkdown
import com.xjtu.toolbox.ui.markdown.IssueRefs
import com.xjtu.toolbox.ui.markdown.LocalIssueRefs
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 帖子正文在第一帧就得在：一镜到底时主帖卡按第一帧的大小算终点，正文晚几帧才出来，卡片就会半路猛长、整页闪一下。
 * 时钟停住不走帧，只看 setContent 那一次组合的结果。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class GithubMarkdownFirstFrameTest {
    @get:Rule val compose = createComposeRule()

    @Test fun bodyIsThereOnTheFirstFrame() {
        initAndroidPlatform(RuntimeEnvironment.getApplication())
        compose.mainClock.autoAdvance = false
        compose.setContent { MiuixTheme { GithubMarkdown("第一段有**加粗**\n\n- 列表项") } }
        compose.onNodeWithText("第一段有加粗", substring = true).assertExists()
        compose.onNodeWithText("列表项", substring = true).assertExists()
    }

    @Test fun resolvedIssueRefDoesNotBlankTheBody() {
        initAndroidPlatform(RuntimeEnvironment.getApplication())
        val refs = object : IssueRefs {
            override val kinds = mutableStateMapOf<Int, GithubRefKind>()
            override fun request(numbers: Set<Int>) = Unit
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            MiuixTheme { CompositionLocalProvider(LocalIssueRefs provides refs) { GithubMarkdown("详见 #12 的讨论") } }
        }
        compose.onNodeWithText("详见 #12 的讨论", substring = true).assertExists()

        // 编号查回来、正文换成带链接的版本：新结果出来以前旧正文一直在，不会有空白的一帧
        refs.kinds[12] = GithubRefKind.DISCUSSION
        repeat(3) {
            compose.mainClock.advanceTimeByFrame()
            compose.onNodeWithText("#12", substring = true).assertExists()
        }
    }
}
