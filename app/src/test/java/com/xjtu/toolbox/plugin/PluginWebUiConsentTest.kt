package com.xjtu.toolbox.plugin

import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class PluginWebUiConsentTest {
    @get:Rule val compose = createComposeRule()

    @Test fun restartNoticeWaitsForPersistenceAndFailedDisableKeepsTheEnabledState() {
        val manifest = PluginPackageManifest(id = "test.run_ui", name = "合成界面扩展",
            type = "web-ui", versionCode = 1, webUi = PluginWebUiPart(WEB_UI_SPORTS_RUN, "ui.js"),
            files = listOf(PluginFileEntry("ui.js", "0".repeat(64), 1)))
        val record = PluginRecord(id = manifest.id, versionCode = 1, versionName = "1.0.0",
            manifest = manifest.toRuntimeManifest())
        var enabled by mutableStateOf(false)
        var pending = CompletableDeferred<Unit>()
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    DetailPage(
                        record = record.copy(enabled = enabled), market = null, broken = false, installedSize = null,
                        uninstalling = false, onBack = {}, onOpenPage = {},
                        onToggleEnabled = {
                            pending.await()
                            enabled = it
                        },
                        onToggleVpn = {}, onOpenTools = {}, onInstall = {}, onUninstall = {},
                    )
                }
            }
        }
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("信任并启用").performClick()
        compose.onNode(isToggleable()).assertHasNoClickAction()
        compose.onNodeWithText("需要重启应用").assertDoesNotExist()
        compose.runOnIdle { pending.complete(Unit) }
        compose.onNodeWithText("需要重启应用").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.onNode(isToggleable()).assertIsOn()

        compose.runOnIdle { pending = CompletableDeferred() }
        compose.onNode(isToggleable()).performClick()
        compose.onNode(isToggleable()).assertHasNoClickAction()
        compose.onNodeWithText("需要重启应用").assertDoesNotExist()
        compose.runOnIdle { pending.completeExceptionally(IllegalStateException("合成写入失败")) }
        compose.onNodeWithText("保存失败").assertIsDisplayed()
        compose.onNodeWithText("合成写入失败").assertIsDisplayed()
        compose.onNodeWithText("需要重启应用").assertDoesNotExist()
        compose.onNodeWithText("知道了").performClick()
        compose.onNode(isToggleable()).assertIsOn().assertHasClickAction()

        compose.runOnIdle { pending = CompletableDeferred() }
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("需要重启应用").assertDoesNotExist()
        compose.runOnIdle { pending.complete(Unit) }
        compose.onNodeWithText("需要重启应用").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.onNode(isToggleable()).assertIsOff()
    }

    @Test fun enablingRequiresConsentToAuthenticatedPageAccessButDisablingDoesNot() {
        val manifest = PluginPackageManifest(id = "test.run_ui", name = "合成界面扩展",
            type = "web-ui", versionCode = 1, webUi = PluginWebUiPart(WEB_UI_SPORTS_RUN, "ui.js"),
            files = listOf(PluginFileEntry("ui.js", "0".repeat(64), 1)))
        val record = PluginRecord(id = manifest.id, versionCode = 1, versionName = "1.0.0", enabled = false,
            manifest = manifest.toRuntimeManifest())
        var enabled by mutableStateOf(false)
        var changes = 0
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    DetailPage(
                        record = record.copy(enabled = enabled), market = null, broken = false, installedSize = null,
                        uninstalling = false, onBack = {}, onOpenPage = {},
                        onToggleEnabled = {
                            enabled = it
                            changes++
                        },
                        onToggleVpn = {}, onOpenTools = {}, onInstall = {}, onUninstall = {},
                    )
                }
            }
        }
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("信任并启用").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, changes) }
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertEquals(0, changes) }
        compose.onNode(isToggleable()).performClick()
        compose.onNodeWithText("信任并启用").performClick()
        compose.onNodeWithText("需要重启应用").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.onNode(isToggleable()).assertIsOn().performClick()
        compose.onNodeWithText("需要重启应用").assertIsDisplayed()
        compose.onNodeWithText("知道了").performClick()
        compose.onNode(isToggleable()).assertIsOff()
        compose.runOnIdle { assertEquals(2, changes) }
    }
}
