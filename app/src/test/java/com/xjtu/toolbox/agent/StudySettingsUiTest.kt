package com.xjtu.toolbox.agent

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.xjtu.toolbox.testing.ComposeTestApplication
import io.github.dzhz.ui.overlay.OverlayHost
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import io.github.dzhz.ui.theme.DzhzTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class StudySettingsUiTest {
    @get:Rule val compose = createComposeRule()

    // 主页面的当前值和弹窗选项同名，分别按设置行和单选按钮查找。
    private fun setting(value: String) = compose.onNode(hasText("检测方式") and hasText(value))

    private fun option(value: String) = compose.onNode(
        hasText(value, substring = true) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton),
    )

    private fun requestExperimentalMode() {
        setting("低频检测").performClick()
        compose.onNodeWithText("选择检测方式").assertExists()
        option("低频检测").assertIsSelected()
        option("无障碍检测")
            .assertIsNotSelected()
            .assert(hasText("实验性", substring = true) and hasText("高敏感权限，停止督学后需手动撤销", substring = true))
            .performClick()
        compose.onNodeWithText("选择检测方式").assertDoesNotExist()
        compose.onNodeWithText("切换到无障碍检测？").assertExists()
        compose.onNodeWithText("系统提示「受限设置」，可返回选择低频检测", substring = true).assertExists()
    }

    @Test fun studyPageSlidesInAndOut() {
        compose.setContent { DzhzTheme(dark = false) { OverlayHost { PidaiPushPreferences() } } }
        val preview = compose.onNodeWithText("提醒预览 · 点气泡换一句")
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("小岱督学").performClick()
            compose.mainClock.advanceTimeBy(96)
            val entering = preview.getUnclippedBoundsInRoot().left
            compose.mainClock.advanceTimeBy(400)
            val settled = preview.getUnclippedBoundsInRoot().left
            assertTrue(entering > settled)

            compose.onNodeWithContentDescription("返回").performClick()
            compose.mainClock.advanceTimeBy(96)
            assertTrue(preview.getUnclippedBoundsInRoot().left > settled)
            compose.mainClock.advanceTimeBy(400)
            preview.assertDoesNotExist()
            compose.onNodeWithText("小岱督学").assertExists()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun experimentalChoiceIsConfirmedAndEndsWithSettingsPage() {
        compose.setContent { DzhzTheme(dark = false) { OverlayHost { PidaiPushPreferences() } } }
        compose.onNodeWithText("未开启").assertExists()
        compose.onNodeWithText("检测方式").assertDoesNotExist()
        compose.onNodeWithText("小岱督学").performClick()
        compose.onNodeWithText("选择应用").assertExists()
        compose.onNodeWithText("说好的只看一眼呢？").performClick()
        compose.onNodeWithText("小岱探头，学习进度如何？").assertExists()

        requestExperimentalMode()
        compose.onNodeWithText("取消").performClick()
        setting("低频检测").assertExists()
        requestExperimentalMode()
        compose.onNodeWithText("同意并切换").performClick()
        setting("无障碍检测").assertExists()
        compose.runOnIdle { assertFalse(StudyReminderService.running) }

        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("检测方式").assertDoesNotExist()
        compose.onNodeWithText("小岱督学").performClick()
        setting("低频检测").assertExists()
    }

    @Test fun switchingBackToLowFrequencyDoesNotRequireConfirmation() {
        compose.setContent { DzhzTheme(dark = false) { OverlayHost { PidaiPushPreferences() } } }
        compose.onNodeWithText("小岱督学").performClick()
        requestExperimentalMode()
        compose.onNodeWithText("同意并切换").performClick()
        setting("无障碍检测").performClick()
        option("无障碍检测").assertIsSelected()
        compose.onNodeWithText("取消").performClick()
        setting("无障碍检测").performClick()
        option("无障碍检测").assertIsSelected()
        option("低频检测").assertIsNotSelected().performClick()
        compose.onNodeWithText("选择检测方式").assertDoesNotExist()
        compose.onNodeWithText("同意并切换").assertDoesNotExist()
        setting("低频检测").assertExists()
        compose.runOnIdle { assertFalse(StudyReminderService.running) }
    }
}
