package com.xjtu.toolbox.notification

import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.xjtu.toolbox.platform.Brief
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.testing.ComposeTestApplication
import io.github.dzhz.ui.motion.LocalReducedEffects
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class NoticeQuickBlockTest {
    @get:Rule val compose = createComposeRule()

    @After fun release() { BriefMessages.sink = null }

    @Test fun longPressCanBlockTwoWordsAndUndoWithoutAnAgent() {
        initAndroidPlatform(RuntimeEnvironment.getApplication())
        val notice = Notification("关于开展教师育人专题培训的通知", "https://example.invalid/notice", NotificationSource.JWC)
        val api = object : NoticeSource {
            override suspend fun page(source: NotificationSource, page: Int) = NotificationPage(listOf(notice), false)
            override suspend fun merged(sources: List<NotificationSource>, page: Int) =
                MergedNotificationPage(listOf(notice), emptySet(), false)
            override suspend fun search(sources: List<NotificationSource>, keyword: String) =
                MergedNotificationPage(emptyList(), emptySet(), false)
        }
        // 撤销条由外壳根部统一画，这里只接住它
        var undo: Brief.Undo? = null
        BriefMessages.sink = { undo = it as? Brief.Undo }
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    NotificationScreen(source = api, onBack = {})
                }
            }
        }

        compose.onNodeWithText(notice.title).performTouchInput { longClick() }
        compose.onNodeWithText("屏蔽词…").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("教师").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("教师").performClick().assertIsOn()
        compose.onNodeWithText("育人").performClick().assertIsOn()
        compose.onNodeWithText("添加屏蔽词").performClick()

        compose.onNodeWithText("没有匹配的通知").assertIsDisplayed()
        compose.runOnIdle { undo!!.onUndo() }
        compose.onNodeWithText(notice.title).assertIsDisplayed()
    }
}
