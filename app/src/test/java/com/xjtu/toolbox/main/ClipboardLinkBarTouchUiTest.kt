package com.xjtu.toolbox.main

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.browser.ClipboardSchoolLink
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import com.xjtu.toolbox.ui.overlay.OpenDrawers
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import com.xjtu.toolbox.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.overlay.OverlayLayer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 剪贴板消息条在**真实层级**下的触摸验收（用真实触摸注入，不只是语义点按）：
 *
 * 上一版把消息条塞进 `OverlayHost` 的根部覆盖层（非交互 `OverlayLayer`），真机上抽屉开着时
 * 整屏（含消息条自己）点哪都没反应——`OverlayLayer` 的「穿透」只对下层兄弟生效，层内可点内容拿不到点击。
 * 这里按 AppRoot 的真实结构摆一遍：`OverlayHost { 壳（页面 + MIUIX 抽屉都画在页面的 Scaffold 里）；AppRoot 最后才画消息条 }`，
 * 守住两件事：
 * 1. 半屏抽屉开着、消息条贴在抽屉上方时：消息条点得到（会打开链接），抽屉里的按钮也点得到，点抽屉不落到下层页面；
 * 2. 画在根部覆盖层里的交互浮层（MorphSheet / MorphDialog / 菜单那一类）开着时：提醒先留着、不记已提醒，
 *    等它收起再出，不会显示在它下面被挡住却已经记成「已提醒」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class ClipboardLinkBarTouchUiTest {
    @get:Rule val compose = createComposeRule()
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val clipboard: ClipboardManager get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
    private val expectedText = "剪贴板校园链接：jwxt.xjtu.edu.cn…"

    @Before fun reset() {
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
    }

    private fun pump(rounds: Int = 8) {
        repeat(rounds) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            Thread.sleep(15)
        }
    }

    private fun pumpUntil(timeoutMs: Long = 15_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(25)
        }
        assertTrue(
            "等待超时：bubble=${ProactiveBubbleHost.message} bar=${ClipboardLinkBar.target} " +
                "enabled=${ClipboardSchoolLink.enabled} suppressed=${ClipboardSchoolLink.suppressed} " +
                "lastAlerted=${ClipboardSchoolLink.lastAlerted(app)} openDrawers=${OpenDrawers.anyOpen}",
            condition(),
        )
    }

    @Test fun overHalfScreenDrawer_barIsClickableAndSheetStaysUsable() {
        var drawerOpen by mutableStateOf(false)
        var pageTaps = 0
        var sheetTaps = 0
        val barOpened = mutableListOf<String>()
        // 开关先关着（setContent 之前不能打开，否则剪贴板读取可能在抽屉打开前就冒了气泡）
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    OverlayHost {
                        // AppRoot：壳里是页面（页面的 Scaffold 自带 MIUIX 抽屉的 popup 宿主），最后才画消息条
                        Box(Modifier.fillMaxSize()) {
                            Scaffold(containerColor = MiuixTheme.colorScheme.surface) {
                                Box(Modifier.fillMaxSize()) {
                                    Box(Modifier.fillMaxSize().clickable { pageTaps++ }) { Text("页面") }
                                    // 主页设置这类抽屉：画在所在页面的 Scaffold 里
                                    OverlayBottomSheet(
                                        show = drawerOpen,
                                        title = "主页设置",
                                        onDismissRequest = { drawerOpen = false },
                                    ) {
                                        Box(Modifier.fillMaxSize()) {
                                            Text(
                                                "抽屉里的按钮",
                                                Modifier.padding(top = 24.dp).clickable { sheetTaps++ },
                                            )
                                            Text("抽屉底部文字", Modifier.padding(top = 200.dp))
                                        }
                                    }
                                }
                            }
                            ClipboardLinkWatcher(bubbleSlotReady = { true })
                            ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); barOpened += l })
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        // 先把抽屉打开（开关还关着），再打开开关触发读取剪贴板
        compose.runOnIdle { drawerOpen = true }
        pump()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        pumpUntil { ClipboardLinkBar.target != null }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertNull("半屏抽屉开着时不冒小岱气泡（会被抽屉盖住）", ProactiveBubbleHost.message)
        assertEquals(link, ClipboardLinkBar.target)
        compose.onNodeWithText(expectedText).assertIsDisplayed()

        // 1) 点抽屉里的按钮：必须点得到（上一版这里失败：整屏点不动）
        compose.onNodeWithText("抽屉里的按钮").performTouchInput { click(center) }
        pump()
        assertEquals("抽屉里的按钮应该能点", 1, sheetTaps)
        assertEquals("点抽屉不应落到下层页面", 0, pageTaps)

        // 2) 点消息条：必须真正触发打开链接（上一版消息条自己也点不动）
        compose.onNodeWithText(expectedText).performTouchInput { click(center) }
        pump()
        assertEquals("点消息条应打开内置浏览器", listOf(link), barOpened)
        assertNull("点过之后消息条收起", ClipboardLinkBar.target)
    }

    @Test fun overRootMorphSheet_reminderWaitsUntilSheetCloses() {
        // 画在根部覆盖层里的交互浮层（MorphSheet / MorphDialog / 菜单）：interactive 的 OverlayLayer 铺满并吃掉全部触摸，
        // 消息条和气泡都画在它下面。开着时提醒先留着、不记已提醒；收起后再出。
        var rootOpen by mutableStateOf(false)
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    OverlayHost {
                        Box(Modifier.fillMaxSize()) {
                            Scaffold(containerColor = MiuixTheme.colorScheme.surface) {
                                Box(Modifier.fillMaxSize()) { Text("页面") }
                            }
                            ClipboardLinkWatcher(bubbleSlotReady = { true })
                            ClipboardLinkBarHost(onOpen = {})
                            // 根部覆盖层里的交互浮层（课程详情这类 MorphSheet 同款 OpenLayer）
                            OverlayLayer(interactive = rootOpen, onBack = { rootOpen = false }) {
                                Box(Modifier.fillMaxSize()) { Text("课程详情抽屉") }
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { rootOpen = true }
        pump()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        pump(20)
        assertNull("根部交互浮层盖着时不冒气泡", ProactiveBubbleHost.message)
        assertNull("也不显示（会被盖住的）底部消息条", ClipboardLinkBar.target)
        assertNull("没显示出去就不记已提醒", ClipboardSchoolLink.lastAlerted(app))
        // 浮层收起：提醒补出来（主界面、没有 MIUIX 抽屉 → 小岱气泡）
        compose.runOnIdle { rootOpen = false }
        pump()
        pumpUntil { ProactiveBubbleHost.message?.id == ClipboardSchoolLink.MESSAGE_ID }
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
    }
}
