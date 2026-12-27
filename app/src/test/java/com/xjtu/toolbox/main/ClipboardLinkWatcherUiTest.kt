package com.xjtu.toolbox.main

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.overlay.rememberOverlayHost
import io.github.dzhz.ui.overlay.OverlayHostState
import io.github.dzhz.ui.overlay.OverlayHost
import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.browser.ClipboardLinkHit
import com.xjtu.toolbox.browser.ClipboardSchoolLink
import com.xjtu.toolbox.browser.ClipboardSnapshot
import com.xjtu.toolbox.browser.clipboardLinkBubbleText
import com.xjtu.toolbox.browser.readClipboardSnapshot
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.testing.ComposeTestApplication
import io.github.dzhz.ui.motion.LocalReducedEffects
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.overlay.TrackOpenSheet
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * 剪贴板里的校园链接 → 提示用户（[ClipboardLinkWatcher] + [ClipboardLinkBarHost]）：
 * - 开关默认关不提示；打开后回前台读一次就提示；同一次复制回前台不再重复提示，重新复制同一条会再提示；
 * - 主界面（小岱球头顶有气泡位）：小岱冒泡，内容只露「剪贴板校园链接：域名…」，点气泡进内置浏览器；
 *   别的气泡在冒时先让位，等它冒完再冒；
 * - 不在主界面（压栈子页 / 小岱页 / 大半屏小岱）：不用悬浮球冒泡，改在底部显示可点的消息条，点它进内置浏览器。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class ClipboardLinkWatcherUiTest {
    private var overlay: OverlayHostState? = null

    @get:Rule val compose = createComposeRule()

    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val clipboard: ClipboardManager get() = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    private val link = "https://jwxt.xjtu.edu.cn/cjcx?xq=1"
    private val expectedText = "剪贴板校园链接：jwxt.xjtu.edu.cn…"
    private var opened = mutableListOf<String>()

    @Before fun reset() {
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

    private fun host(enabled: Boolean, focused: Boolean = true, bubbleSlotReady: Boolean = true) {
        ClipboardSchoolLink.setEnabled(app, enabled)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { bubbleSlotReady }, focused = { focused })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
    }

    private fun waitForClipboardBubble() {
        pumpUntil {
            ProactiveBubbleHost.message?.id == ClipboardSchoolLink.MESSAGE_ID
        }
    }

    private fun waitForBottomBar() {
        pumpUntil { ClipboardLinkBar.target != null }
    }

    /**
     * 推进测试时钟并等主线程空闲，直到 [condition] 成立或真实时间超时。
     * 读剪贴板在 IO 线程上、结果回主线程是 posted message：Robolectric 的 PAUSED looper 下
     * 光靠 `waitUntil` 推帧不一定把那条消息跑掉，所以这里每轮都 `waitForIdle` 并让出真实时间。
     */
    private fun pumpUntil(timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            if (condition()) return
            Thread.sleep(15)
        }
        assertTrue("等待超时：bubble=${ProactiveBubbleHost.message} bar=${ClipboardLinkBar.target}", condition())
    }

    /** 推几帧并让真实时间走一点：给 IO 上的读剪贴板与回主线程的消息留出余地。 */
    private fun pumpFrames(rounds: Int = 6) {
        repeat(rounds) {
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            Thread.sleep(15)
        }
    }

    @Test fun switchOffByDefaultNeverBubblesEvenWhenClipboardHasACampusLink() {
        host(enabled = false)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertNull("开关关着不该冒泡", ProactiveBubbleHost.message)
        assertNull("开关关着也不显示底部消息条", ClipboardLinkBar.target)
        assertEquals(link, clipboard.primaryClip?.getItemAt(0)?.text?.toString())
    }

    @Test fun onMainPageBubblesWithDomainOnlyAndClickOpensTheBuiltInBrowser() {
        host(enabled = true, bubbleSlotReady = true)
        waitForClipboardBubble()
        val msg = ProactiveBubbleHost.message!!
        // 冒泡内容包含链接，但只露域名 + …
        assertEquals(expectedText, msg.text)
        assertEquals(clipboardLinkBubbleText(link), msg.text)
        assertFalse(msg.text.contains("cjcx"))
        assertEquals(AppRoute.Browser(link, external = true), msg.openRoute)
        assertEquals("点气泡直接进浏览器，不进小岱对话", "", msg.prompt)
        // 真冒上去那一刻才记「已提醒」；主界面走气泡，不走底部消息条
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertNull(ClipboardLinkBar.target)
    }

    @Test fun offMainPageShowsBottomBarInsteadOfOrbBubbleAndClickOpensBrowser() {
        host(enabled = true, bubbleSlotReady = false)
        waitForBottomBar()
        // 不在主界面：不冒泡（不用悬浮球冒泡），改显示底部消息条
        assertNull("不在主界面时不用悬浮球冒泡", ProactiveBubbleHost.message)
        assertEquals(link, ClipboardLinkBar.target)
        assertEquals("消息条显示出去那一刻就记已提醒", link, ClipboardSchoolLink.lastAlerted(app)?.target)
        // 消息条文案：只露域名 + …，不露路径参数
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 点消息条：直接用内置浏览器打开
        compose.onNodeWithText(expectedText).performClick()
        compose.waitForIdle()
        assertEquals(listOf(link), opened)
        assertNull("点过之后消息条收起", ClipboardLinkBar.target)
    }

    @Test fun bottomBarAutoDismissesAfterAFewSecondsAndDoesNotComeBackForTheSameLink() {
        host(enabled = true, bubbleSlotReady = false)
        waitForBottomBar()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 6 秒后自己收起
        compose.mainClock.advanceTimeBy(CLIPBOARD_LINK_BAR_MS + 500)
        compose.waitForIdle()
        assertNull("到点自动收起", ClipboardLinkBar.target)
        assertTrue(opened.isEmpty())
        // 再回前台（重新读一次剪贴板）：同一条已经提醒过，不再显示
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertNull(ClipboardLinkBar.target)
        assertNull(ProactiveBubbleHost.message)
    }

    @Test fun closeButtonDismissesBottomBarWithoutOpeningTheLink() {
        host(enabled = true, bubbleSlotReady = false)
        waitForBottomBar()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 右边有个关闭的叉：点了只收起消息条，不进浏览器
        compose.onNodeWithContentDescription(CLIPBOARD_LINK_BAR_CLOSE_DESC).assertIsDisplayed().performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertNull("点叉后消息条收起", ClipboardLinkBar.target)
        assertTrue("点叉不会打开链接", opened.isEmpty())
        assertNull(ProactiveBubbleHost.message)
        // 收起后同一次复制回前台也不再弹
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertNull(ClipboardLinkBar.target)
        assertNull(ProactiveBubbleHost.message)
    }

    @Test fun horizontalSwipeDismissesBottomBar() {
        host(enabled = true, bubbleSlotReady = false)
        waitForBottomBar()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        // 往左横滑一整条：滑出屏幕并收起，不打开链接
        compose.onNodeWithContentDescription("打开剪贴板里的校园链接：$expectedText").performTouchInput {
            val y = centerY
            swipe(start = Offset(right - 2f, y), end = Offset(left + 2f, y), durationMillis = 200)
        }
        compose.mainClock.advanceTimeBy(800)
        compose.waitForIdle()
        assertNull("左滑后消息条收起", ClipboardLinkBar.target)
        assertTrue("横滑不会打开链接", opened.isEmpty())
        assertNull(ProactiveBubbleHost.message)
    }

    @Test
    fun shortSlowDragSpringsBackWithoutDismissing() {
        host(enabled = true, bubbleSlotReady = false)
        waitForBottomBar()
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        // 只慢慢挪了一小段（没到阈值、也没甩起来）：弹回原位，不误关
        compose.onNodeWithContentDescription("打开剪贴板里的校园链接：$expectedText").performTouchInput {
            val y = centerY
            swipe(start = Offset(right - 2f, y), end = Offset(right - 26f, y), durationMillis = 900)
        }
        compose.mainClock.advanceTimeBy(600)
        compose.waitForIdle()
        assertEquals("没滑够不关掉", link, ClipboardLinkBar.target)
        assertTrue(opened.isEmpty())
        compose.onNodeWithText(expectedText).assertIsDisplayed()
    }

    @Test fun sameLinkStaysQuietOnReturningToForeground() {
        var focused by mutableStateOf(true)
        ClipboardSchoolLink.setEnabled(app, true)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { focused })
                }
            }
        }
        waitForClipboardBubble()
        // 冒完收起（用户点开 / 划掉 / 超时），同一条链接还在剪贴板里
        compose.runOnIdle { ProactiveBubbleHost.clear() }
        // 切到后台再回前台：失焦 → 重新聚焦，重新读一次剪贴板
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpFrames(rounds = 20)
        assertNull("同一条链接回前台不再冒", ProactiveBubbleHost.message)

        // 剪贴板换成另一条校园链接（省了协议头的写法），再回前台：冒新的
        val other = "ywtb.xjtu.edu.cn/main.html"
        val otherTarget = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", other))
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpUntil {
            ProactiveBubbleHost.message?.openRoute == AppRoute.Browser(otherTarget, external = true)
        }
        assertEquals("剪贴板校园链接：ywtb.xjtu.edu.cn…", ProactiveBubbleHost.message?.text)
    }

    @Test fun recopyingTheSameLinkAlertsAgain() {
        var focused by mutableStateOf(true)
        ClipboardSchoolLink.setEnabled(app, true)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { focused })
                }
            }
        }
        waitForClipboardBubble()
        compose.runOnIdle { ProactiveBubbleHost.clear() }
        // 模拟「用户重新复制了一次同一条链接」：剪贴板里还是那条，但系统记的剪贴板时间戳变成了新的。
        // 上一次提醒记的是旧时间戳（这里把落盘的那次调成和当前时间戳不同即可，不依赖 Robolectric 怎么给时间戳赋值）。
        val stamp = readClipboardSnapshot(app)?.stamp ?: 0L
        // 故意把落盘时间戳错开 1 ms：若它恰好和当前相同（极端巧合）就再错开一点
        ClipboardSchoolLink.markAlerted(app, ClipboardLinkHit(link, if (stamp != Long.MAX_VALUE - 1) stamp + 1 else stamp - 1))
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        waitForClipboardBubble()
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(AppRoute.Browser(link, external = true), ProactiveBubbleHost.message?.openRoute)
        // 这一次提醒之后，同一次复制再回前台又安静了
        compose.runOnIdle { ProactiveBubbleHost.clear() }
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpFrames(rounds = 20)
        assertNull("同一次复制回前台不再重复冒", ProactiveBubbleHost.message)
    }

    @Test fun onMainPageWaitsWhileAnotherBubbleIsShowing() {
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                }
            }
        }
        // 先让别的气泡在冒，再打开开关：让它先冒完，不抢位置
        compose.runOnIdle {
            ProactiveBubbleHost.message = ProactiveMessage(id = "other", text = "别的提醒")
            ClipboardSchoolLink.setEnabled(app, true)
        }
        pumpFrames(rounds = 10)
        assertEquals("other", ProactiveBubbleHost.message?.id)
        assertNull("被挡下的那次不算提醒过", ClipboardSchoolLink.lastAlerted(app))
        assertNull("主界面不走底部消息条", ClipboardLinkBar.target)
        // 位置空出来：立刻冒剪贴板这条
        compose.runOnIdle { ProactiveBubbleHost.clear() }
        waitForClipboardBubble()
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    @Test fun turningSwitchOffWithdrawsShownBubbleAndBottomBar() {
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = {})
                    LaunchedEffect(Unit) { ClipboardSchoolLink.enabled = true }
                }
            }
        }
        compose.waitForIdle()
        ClipboardSchoolLink.setEnabled(app, true)
        waitForClipboardBubble()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, false) }
        pumpFrames(rounds = 10)
        assertNull("关掉开关：已冒出的气泡一并收回", ProactiveBubbleHost.message)
        // 底部消息条同理
        compose.runOnIdle {
            ClipboardSchoolLink.setEnabled(app, true)
            ClipboardLinkBar.show("https://ywtb.xjtu.edu.cn/main.html")
        }
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        assertTrue(ClipboardLinkBar.target != null)
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, false) }
        pumpFrames(rounds = 10)
        assertNull("关掉开关：底部消息条一并收回", ClipboardLinkBar.target)
        assertNull(ProactiveBubbleHost.message)
    }

    @Test fun unfocusedWindowDoesNotReadTheClipboard() {
        host(enabled = true, focused = false)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        assertNull("窗口没焦点时不读剪贴板、不冒泡", ProactiveBubbleHost.message)
        assertNull("窗口没焦点时也不显示底部消息条", ClipboardLinkBar.target)
    }

    // ── 系统「默认打开」进来时不冒剪贴板提醒 ──

    @Test fun defaultOpenLaunchShowsNoClipboardReminderAndMarksTheCopyAsAlerted() {
        var focused by mutableStateOf(true)
        ClipboardSchoolLink.setEnabled(app, true)
        // 系统「默认打开」把校园链接交给盒子那一刻：启动入口（MainActivity.consumeLaunchIntent）先置位抑制，
        // 再挂界面。剪贴板里正是刚点的那条链接。
        ClipboardSchoolLink.suppressNextAlert(link)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { focused })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        pumpFrames(rounds = 20)
        assertNull("默认打开进来这一趟不冒气泡", ProactiveBubbleHost.message)
        assertNull("也不显示底部消息条", ClipboardLinkBar.target)
        // 审核 #1131 三轮：导航落地前不记为已提醒，监听器只负责不冒提醒；由 LaunchRouteEffect 确认打开后结清
        assertNull("导航落地前不记已提醒", ClipboardSchoolLink.lastAlerted(app))
        assertTrue("抑制还等着导航落地", ClipboardSchoolLink.suppressed)
        compose.runOnIdle { settleSchoolLinkLaunch(app, AppRoute.Browser(link, external = true), opened = true) }
        assertEquals("导航落地后这次复制记为已提醒（落盘）", link, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertFalse("抑制已消费，恢复正常检查", ClipboardSchoolLink.suppressed)
        // 之后切后台再回前台：同一条剪贴板不会再冒出来
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpFrames(rounds = 20)
        assertNull("回前台也不再为同一条弹", ProactiveBubbleHost.message)
        assertNull(ClipboardLinkBar.target)
    }

    @Test fun defaultOpenWhileAppIsAlreadyOpenAlsoStaysQuiet() {
        // 盒子本来在前台（已冒过一条并收起），用户又点了一条系统默认打开交给盒子的新链接：
        // onNewIntent → consumeLaunchIntent 同样置位抑制，这一趟不冒、把新复制的这条记为已提醒。
        host(enabled = true, focused = true, bubbleSlotReady = true)
        waitForClipboardBubble()
        compose.runOnIdle { ProactiveBubbleHost.clear() }
        val other = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", other))
        compose.runOnIdle { ClipboardSchoolLink.suppressNextAlert(other) }
        pumpFrames(rounds = 20)
        assertNull("运行中又被默认打开拉起：这一趟不冒气泡", ProactiveBubbleHost.message)
        assertNull("也不显示底部消息条", ClipboardLinkBar.target)
        assertEquals("落地前不把新复制的 other 记成已提醒", link, ClipboardSchoolLink.lastAlerted(app)?.target)
        compose.runOnIdle { settleSchoolLinkLaunch(app, AppRoute.Browser(other, external = true), opened = true) }
        assertEquals("新复制的这条记为已提醒", other, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertFalse(ClipboardSchoolLink.suppressed)
        // 再切一次前后台：同一条也不会补冒
        compose.runOnIdle { ClipboardLinkBar.clear() }
        pumpFrames(rounds = 20)
        assertNull(ProactiveBubbleHost.message)
        assertNull(ClipboardLinkBar.target)
    }

    @Test fun defaultOpenDoesNotSwallowADifferentClipboardCopyAndLaterRecopyStillAlerts() {
        // #1131 审核：剪贴板里是别的校园链接（不是刚默认打开的那条）：不该被这次启动吞掉，照常提醒。
        // 不在主界面 → 底部消息条。
        val other = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", other))
        var focused by mutableStateOf(true)
        ClipboardSchoolLink.setEnabled(app, true)
        ClipboardSchoolLink.suppressNextAlert(link)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(bubbleSlotReady = { false }, focused = { focused })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        waitForBottomBar()
        assertEquals(other, ClipboardLinkBar.target)
        assertNull("不在主界面不冒气泡", ProactiveBubbleHost.message)
        assertEquals(other, ClipboardSchoolLink.lastAlerted(app)?.target)
        // 导航还没落地：别的链接的提醒照常显示了，但针对 link 的抑制仍在等导航结清
        assertTrue("link 的抑制仍在等导航落地", ClipboardSchoolLink.suppressed)
        compose.runOnIdle { settleSchoolLinkLaunch(app, AppRoute.Browser(link, external = true), opened = false) }
        assertFalse("导航失败撤销抑制", ClipboardSchoolLink.suppressed)
        assertEquals("别的链接的已提醒记录不受影响", other, ClipboardSchoolLink.lastAlerted(app)?.target)
        // 用户之后又复制了另一条校园链接再回前台：正常提醒，不受影响
        val next = "https://library.xjtu.edu.cn/"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", next))
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpUntil { ClipboardLinkBar.target == next }
    }

    // ── 半屏抽屉开着时：剪贴板提醒改走底部消息条、主动气泡先不冒 ──

    @Test fun halfScreenDrawerSendsClipboardReminderToBottomBarInsteadOfBubble() {
        var drawerOpen by mutableStateOf(false)
        // 先关着，免得抽屉还没开就冒了气泡；抽屉开了之后再把开关打开触发读取
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    io.github.dzhz.ui.overlay.OverlayHost {
                    overlay = rememberOverlayHost()
                    // 抽屉状态由 RoundSheet 包装自己登记（和 22 个调用处同一个入口）；
                    // 落点由 watcher 自己按 OpenSheets 判定，这里只传「本来就有气泡位」（和 AppRoot 一样）
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                    RoundSheet(show = drawerOpen, title = "主页设置", onDismissRequest = { drawerOpen = false }) {
                        io.github.dzhz.ui.controls.Text(text = "抽屉内容")
                    }
                    }
                }
            }
        }
        compose.waitForIdle()
        // 先把抽屉打开（先登记），再让它去读剪贴板：不能冒气泡
        compose.runOnIdle { drawerOpen = true }
        pumpFrames()
        assertTrue("抽屉开着时 OpenSheets 应该有计数", checkNotNull(overlay).sheets.anyOpen)
        // 再打开开关触发一次读取（剪贴板里就是校园链接）。抽屉此时已经登记，watcher 自己会改走底部消息条
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        waitForBottomBar()
        assertNull("半屏抽屉开着时不冒小岱气泡（会被抽屉盖住）", ProactiveBubbleHost.message)
        assertEquals(link, ClipboardLinkBar.target)
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 点消息条：进内置浏览器
        compose.onNodeWithText(expectedText).performClick()
        compose.waitForIdle()
        assertEquals(listOf(link), opened)
        // 关掉抽屉：计数归零，半屏小岱 / 气泡位交还给主界面
        compose.runOnIdle { drawerOpen = false }
        pumpFrames()
        assertFalse("抽屉关了 OpenSheets 应该归零", checkNotNull(overlay).sheets.anyOpen)
    }

    @Test fun openingACampusLinkFromTheBarCollapsesTheHalfScreenPidaiFirst() {
        var hover = true
        val order = mutableListOf<String>()
        openClipboardLink(
            link,
            collapsePidai = { hover = false; order += "collapse" },
            open = { route -> order += "open:$route" },
        )
        assertEquals("先收起半屏小岱，再打开浏览器", listOf("collapse", "open:${AppRoute.Browser(link, external = true)}"), order)
        assertFalse(hover)
        assertNull("点过之后消息条收起", ClipboardLinkBar.target)
    }

    @Test fun separateWindowDrawerHoldsTheReminderUntilItCloses() {
        // 没有覆盖层宿主时抽屉会另开一个窗口：主窗口里的气泡和底部消息条都会被它挡住。
        // 有它开着时提醒先留着、不记「已提醒」；它一关就补冒出来。
        var windowDrawerOpen by mutableStateOf(false)
        // 先关着开关，免得抽屉还没开就先冒了；抽屉开了再打开开关触发读取
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    OverlayHost {
                    overlay = rememberOverlayHost()
                    TrackOpenSheet(windowDrawerOpen, separateWindow = true)
                    // 只传「不在小岱页、不在压栈页、大屏小岱没开」这一份（和 AppRoot 一样）；抽屉盖没盖由 watcher 自己看
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                    }
                }
            }
        }
        compose.runOnIdle { windowDrawerOpen = true }
        pumpFrames()
        assertTrue(checkNotNull(overlay).sheets.anyWindowOpen)
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        // 等一段时间：既没有气泡也没有消息条，也没有被误记成已提醒
        pumpFrames(rounds = 20)
        assertNull("独立窗口抽屉开着时不冒气泡", ProactiveBubbleHost.message)
        assertNull("也不显示（会被挡住的）底部消息条", ClipboardLinkBar.target)
        assertNull("没显示出去就不记已提醒", ClipboardSchoolLink.lastAlerted(app))
        // 关掉抽屉：提醒补出来
        compose.runOnIdle { windowDrawerOpen = false }
        pumpFrames()
        assertFalse(checkNotNull(overlay).sheets.anyWindowOpen)
        waitForClipboardBubble()
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(link, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    // ── #1131 审核：延迟显示期间剪贴板变了 / 等气泡位时抽屉开了 ──

    @Test fun pendingReminderIsRevalidatedAgainstTheClipboardBeforeShowing() {
        // 剪贴板读到了校园链接，但被独立窗口抽屉挡着一直没显示；等的时候剪贴板被清空 / 换成普通文本：
        // 抽屉关掉后不能拿旧目标冒充「剪贴板里的链接」去冒泡或弹消息条，也不该记成已提醒。
        var windowDrawerOpen by mutableStateOf(false)
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    OverlayHost {
                    overlay = rememberOverlayHost()
                    TrackOpenSheet(windowDrawerOpen, separateWindow = true)
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = {})
                    }
                }
            }
        }
        compose.runOnIdle { windowDrawerOpen = true }
        pumpFrames()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        pumpFrames(rounds = 20)
        assertNull(ProactiveBubbleHost.message)
        assertNull(ClipboardLinkBar.target)
        // 延迟期间剪贴板换成普通文字（不再是校园链接）
        clipboard.setPrimaryClip(ClipData.newPlainText("test", "明天下午三点开组会"))
        compose.runOnIdle { windowDrawerOpen = false }
        pumpFrames(rounds = 30)
        assertNull("剪贴板已经不是那条链接：不该再冒旧的提醒", ProactiveBubbleHost.message)
        assertNull("也不该显示底部消息条", ClipboardLinkBar.target)
        assertNull("没显示出去就不记已提醒", ClipboardSchoolLink.lastAlerted(app))
    }

    @Test fun pendingReminderShowsTheNewCopyWhenClipboardChangedWhileWaiting() {
        // 等独立窗口抽屉关的期间用户又复制了另一条校园链接：出来的是新的那条，不是旧的
        var windowDrawerOpen by mutableStateOf(false)
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    OverlayHost {
                    overlay = rememberOverlayHost()
                    TrackOpenSheet(windowDrawerOpen, separateWindow = true)
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = {})
                    }
                }
            }
        }
        compose.runOnIdle { windowDrawerOpen = true }
        pumpFrames()
        compose.runOnIdle { ClipboardSchoolLink.setEnabled(app, true) }
        pumpFrames(rounds = 20)
        val newer = "https://ywtb.xjtu.edu.cn/main.html"
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(50))
        clipboard.setPrimaryClip(ClipData.newPlainText("test", newer))
        compose.runOnIdle { windowDrawerOpen = false }
        pumpUntil { ProactiveBubbleHost.message?.openRoute == AppRoute.Browser(newer, external = true) }
        assertEquals("剪贴板校园链接：ywtb.xjtu.edu.cn…", ProactiveBubbleHost.message?.text)
        assertEquals(newer, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    @Test fun openingADrawerWhileWaitingForAnotherBubbleSwitchesToBottomBar() {
        // 主界面有气泡位，但别的气泡正占着：剪贴板提醒在等气泡位。这时用户打开了半屏抽屉（气泡位被抽屉盖住），
        // 不应该一直干等到抽屉关，而是立刻改走底部消息条。
        var drawerOpen by mutableStateOf(false)
        ClipboardSchoolLink.setEnabled(app, false)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    io.github.dzhz.ui.overlay.OverlayHost {
                    ClipboardLinkWatcher(bubbleSlotReady = { true }, focused = { true })
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                    RoundSheet(show = drawerOpen, title = "主页设置", onDismissRequest = { drawerOpen = false }) {
                        io.github.dzhz.ui.controls.Text(text = "抽屉内容")
                    }
                    }
                }
            }
        }
        compose.waitForIdle()
        // 先让别的气泡占着位，再打开剪贴板识别：提醒进入等待气泡位
        compose.runOnIdle {
            ProactiveBubbleHost.message = ProactiveMessage(id = "other", text = "别的提醒")
            ClipboardSchoolLink.setEnabled(app, true)
        }
        pumpFrames(rounds = 20)
        assertEquals("other", ProactiveBubbleHost.message?.id)
        assertNull("气泡位被占着时还没显示", ClipboardLinkBar.target)
        assertNull("被挡下的那次不算提醒过", ClipboardSchoolLink.lastAlerted(app))
        // 打开半屏抽屉：气泡位不再可用 → 立刻走底部消息条，不等抽屉关
        compose.runOnIdle { drawerOpen = true }
        waitForBottomBar()
        assertEquals(link, ClipboardLinkBar.target)
        assertEquals("别的气泡还在，不抢它", "other", ProactiveBubbleHost.message?.id)
        assertEquals("消息条显示出去就记已提醒", link, ClipboardSchoolLink.lastAlerted(app)?.target)
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 关掉抽屉后不会重复再冒一次（已提醒过）
        compose.runOnIdle { drawerOpen = false; ProactiveBubbleHost.clear() }
        pumpFrames(rounds = 20)
        assertNull("提醒过的不再重复冒泡", ProactiveBubbleHost.message)
    }

    // ── #1131 三轮审核：复核挂起期间状态变了 ──

    @Test fun bubbleSlotGoingAwayDuringClipboardRecheckPublishesBottomBarInsteadOfBubble() {
        // 审核原话场景：复核剪贴板要挂起在 IO 上；等它返回的这段时间里用户打开了子页（气泡位没了），
        // 而调用方还没重组、传进来的旧布尔快照还是 true。守卫必须现读气泡位 → 不能冒泡、不能记已提醒后
        // 把气泡留到回主界面才显示；要改走底部消息条（这里本窗口就是主界面、子页画在同一个窗口的根部，消息条可见）。
        var slot by mutableStateOf(true)
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var rechecks = 0
        ClipboardSchoolLink.setEnabled(app, true)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { slot },
                        focused = { true },
                        recheck = { context, hit ->
                            rechecks++
                            if (rechecks == 1) {
                                // 第一次复核卡住：等测试模拟「复核期间用户进了子页」
                                gate.await()
                            }
                            com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        // 先占住复核：等它挂起后把气泡位收走，但不触发任何会重启 effect 的重组（slot 是普通闭包变量，不是 state key）
        pumpUntil { rechecks == 1 }
        slot = false
        gate.complete(Unit)
        waitForBottomBar()
        assertNull("气泡位没了就不能占气泡位冒泡", ProactiveBubbleHost.message)
        assertEquals(link, ClipboardLinkBar.target)
        assertEquals("消息条显示出去才记已提醒", link, ClipboardSchoolLink.lastAlerted(app)?.target)
        compose.mainClock.advanceTimeBy(300)
        compose.waitForIdle()
        compose.onNodeWithText(expectedText).assertIsDisplayed()
        // 之后回到主界面：提醒已经以消息条显示过，不会再补冒气泡
        compose.runOnIdle { slot = true }
        pumpFrames(rounds = 20)
        assertNull("提醒过的不再补冒气泡", ProactiveBubbleHost.message)
    }

    @Test fun suppressedDefaultOpenLeavesNoDurableAlertUntilNavigationLands() {
        // 默认打开 A、剪贴板里就是 A：导航还没落地时切后台再回来，仍不冒提醒、也不写盘；
        // 导航失败撤销抑制后，同一次复制立刻照常提醒（不能落得「既没打开页面、也没提醒」）。
        val a = link
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        var focused by mutableStateOf(true)
        // 审核 #1131 四轮：用显式信号（复核已被调用）证明 IO 上的扫描确实跑完了、且显示流程已经走到「被抑制」这一步，
        // 不只推几帧就断言安静——否则扫描晚于抑制释放时，安静断言会假通过。
        var rechecks = 0
        ClipboardSchoolLink.setEnabled(app, true)
        ClipboardSchoolLink.suppressNextAlert(a)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { focused },
                        recheck = { context, hit ->
                            rechecks++
                            com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        // 第一次前台扫描已完成，显示流程复核过并因抑制挂起
        pumpUntil { rechecks >= 1 }
        assertNull("导航未落地：不冒气泡", ProactiveBubbleHost.message)
        assertNull("导航未落地：不弹消息条", ClipboardLinkBar.target)
        assertNull("导航未落地：不记已提醒", ClipboardSchoolLink.lastAlerted(app))
        // 切后台再回来：抑制仍在，仍安静
        compose.runOnIdle { focused = false }
        pumpFrames()
        val beforeRefocus = rechecks
        compose.runOnIdle { focused = true }
        // 第二次前台扫描也已完成并复核过
        pumpUntil { rechecks > beforeRefocus }
        assertNull(ProactiveBubbleHost.message)
        assertNull(ClipboardSchoolLink.lastAlerted(app))
        // 导航没落地（被后来的启动替换 / 离线 / 维护）：撤销抑制 → 同一次复制照常提醒
        compose.runOnIdle { settleSchoolLinkLaunch(app, AppRoute.Browser(a, external = true), opened = false) }
        waitForClipboardBubble()
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(a, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    @Test fun landedDefaultOpenWhoseSettlementWasDeferredIsCompletedByTheNextFocusedScan() {
        // 审核 #1131 四轮：导航已落地，但结清那一刻窗口没焦点 / 读不成 → 抑制保留、不写盘；
        // 之后窗口回到前台有焦点，监听器这次扫描先把已打开的那次复制记为已提醒并解除抑制，
        // 不能把同一次复制当成新的再提醒一遍。
        val a = link
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        var focused by mutableStateOf(true)
        // 复核被调用且结果是 Deferred 的次数：显式证明显示流程已经走到「被抑制、先挂起」这一步
        var deferredChecks = 0
        // 复核结果不是 Deferred 的次数：只有补结清（IO）完成、抑制解除后，复核才会给出非 Deferred 的结论
        var settledChecks = 0
        ClipboardSchoolLink.setEnabled(app, true)
        val hold = ClipboardSchoolLink.suppressNextAlert(a)!!
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { focused },
                        recheck = { context, hit ->
                            val result = com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                            if (result == com.xjtu.toolbox.browser.PendingRecheck.Deferred) deferredChecks++ else settledChecks++
                            result
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        // 等扫描确实跑完、显示流程复核过并因抑制挂起（结果仍是 Deferred）
        pumpUntil { deferredChecks >= 1 }
        // 导航已落地；结清时窗口失焦（canRead=false）：不读剪贴板，抑制保留
        compose.runOnIdle {
            assertTrue(ClipboardSchoolLink.markLaunchLanded(hold))
            assertEquals(
                com.xjtu.toolbox.browser.LaunchSettlement.Deferred,
                ClipboardSchoolLink.commitSuppressedLaunch(app, a, hold, canRead = { false }),
            )
        }
        pumpFrames(rounds = 10)
        assertTrue("落地但未结清：抑制还在", ClipboardSchoolLink.suppressed)
        assertNull("还没写盘", ClipboardSchoolLink.lastAlerted(app))
        assertNull("不冒气泡", ProactiveBubbleHost.message)
        // 回到前台有焦点：这次扫描补结清 → 记为已提醒、解除抑制，不再提醒同一次复制
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        // 等补结清后的复核确实给出结论（不是 Deferred），而不只是等几个帧
        pumpUntil { settledChecks >= 1 }
        assertEquals("补结清后已写盘", a, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertFalse("补结清后解除抑制", ClipboardSchoolLink.suppressed)
        pumpFrames(rounds = 10)
        assertNull("已补记为提醒过，不再冒气泡", ProactiveBubbleHost.message)
        assertNull(ClipboardLinkBar.target)
    }

    @Test fun copyWhoseSuppressionWasReplacedByAnUnrelatedLaunchAlertsWithoutWaitingForTheNewLaunch() {
        // 审核 #1131 四轮：A 的抑制被无关的新启动 B 替换（A 的抑制已撤销），A 不该一直等 B 结清才提醒。
        val a = link
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        ClipboardSchoolLink.setEnabled(app, true)
        ClipboardSchoolLink.suppressNextAlert(a)
        // 审核 #1131 五轮：用注入的复核回调证明 A 的显示流程确实已经走到「被抑制、挂起等待」这一步（返回过 Deferred），
        // 再替换成 B；不能只推几帧就断言——否则扫描晚于替换完成时 A 会直接显示，断言假通过。
        var deferredChecks = 0
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { true },
                        recheck = { context, hit ->
                            val result = com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                            if (result == com.xjtu.toolbox.browser.PendingRecheck.Deferred) deferredChecks++
                            result
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { link -> ClipboardLinkBar.clear(); opened += link })
                }
            }
        }
        pumpUntil { deferredChecks >= 1 }
        assertNull("A 被抑制期间不冒气泡", ProactiveBubbleHost.message)
        assertNull("A 被抑制期间不记已提醒", ClipboardSchoolLink.lastAlerted(app))
        // B 的启动到来：抑制换成 B，A 的抑制已被撤销
        compose.runOnIdle { ClipboardSchoolLink.suppressNextAlert(b) }
        // A 的提醒不必等 B 结清：B 的抑制一直留着（尚未落地），A 仍照常冒泡
        waitForClipboardBubble()
        assertEquals(expectedText, ProactiveBubbleHost.message?.text)
        assertEquals(a, ClipboardSchoolLink.lastAlerted(app)?.target)
        assertTrue("B 的抑制还在等它自己落地", ClipboardSchoolLink.isSuppressedTarget(b))
    }

    // ── 审核 #1131 五轮（#1145）：发布前现读焦点、同一把锁里复查已提醒、落地待结清的 A 不被后来的 B 冲掉 ──

    @Test fun losingFocusWhileClipboardRecheckIsInFlightPublishesNothingAndRecordsNothing() {
        // 复核在 IO 上挂起期间失焦：等它返回时不能再用启动这次 effect 时的 focused 快照通过守卫，
        // 否则会记成已提醒、消息条却被失焦的宿主藏着，回前台后再带着新的 6 秒计时冒出来。
        // 焦点用普通变量（不是 Compose 状态）：Watcher 只在组合期读一次 focused() 作重组 key，
        // 这样中途失焦不会重启 / 取消正在挂起的复核 effect，真正走到 publishBottomBar 里的实时焦点守卫。
        // （审核 #1147：之前用 mutableStateOf，失焦直接取消 effect，守卫有没有都一样通过。）
        var focused = true
        var rechecks = 0
        var guardReached = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        ClipboardSchoolLink.setEnabled(app, true)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { false },
                        focused = { focused },
                        recheck = { context, hit ->
                            rechecks++
                            if (rechecks == 1) gate.await()
                            // 复核返回后再记一次焦点读取：active() 在 publishBottomBar 里被现读，这次读取必须已经看到失焦
                            guardReached++
                            com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                }
            }
        }
        pumpUntil { rechecks == 1 }
        // 复核挂起中失焦（普通变量：不触发重组、不取消 effect；active() 必须现读它）
        compose.runOnIdle { focused = false }
        compose.runOnIdle { gate.complete(Unit) }
        pumpFrames(rounds = 20)
        assertEquals("复核应已返回并走过发布前守卫", 1, guardReached)
        assertNull("失焦后复核返回：不显示消息条", ClipboardLinkBar.target)
        assertNull("也不冒气泡", ProactiveBubbleHost.message)
        assertNull("没显示出去就不记已提醒", ClipboardSchoolLink.lastAlerted(app))
    }

    @Test fun losingFocusWhileBubbleRecheckIsInFlightPublishesNothingAndRecordsNothing() {
        // 主界面气泡这一路同理：复核返回时已失焦，不能把气泡写进宿主并记为已提醒。
        // 同前：焦点用普通变量，失焦不取消挂起的 effect，守卫要真正走到 publishBubble。
        var focused = true
        var rechecks = 0
        var guardReached = 0
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        ClipboardSchoolLink.setEnabled(app, true)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { focused },
                        recheck = { context, hit ->
                            rechecks++
                            if (rechecks == 1) gate.await()
                            guardReached++
                            com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                        },
                    )
                }
            }
        }
        pumpUntil { rechecks == 1 }
        compose.runOnIdle { focused = false }
        compose.runOnIdle { gate.complete(Unit) }
        pumpFrames(rounds = 20)
        assertEquals("复核应已返回并走过发布前守卫", 1, guardReached)
        assertNull("失焦后复核返回：不冒气泡", ProactiveBubbleHost.message)
        assertNull("没显示出去就不记已提醒", ClipboardSchoolLink.lastAlerted(app))
    }

    @Test fun reminderIsNotPublishedWhenAnotherComponentAcknowledgedTheSameCopyDuringRecheck() {
        // 复核返回 Current 之后、真正发布之前，别的组件（匹配的默认打开落地）已把同一次复制记为已提醒并清掉抑制：
        // 发布前必须在同一把锁里复查已提醒记录，不能再弹一次。
        val a = link
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        ClipboardSchoolLink.setEnabled(app, true)
        var acknowledgedByOther = 0
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { true },
                        recheck = { context, hit ->
                            val result = com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                            if (result == com.xjtu.toolbox.browser.PendingRecheck.Current) {
                                // 模拟并发的另一个组件在这一刻把同一次复制记为已提醒
                                ClipboardSchoolLink.markAlerted(context, hit)
                                acknowledgedByOther++
                            }
                            result
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                }
            }
        }
        pumpUntil { acknowledgedByOther >= 1 }
        pumpFrames(rounds = 20)
        assertNull("同一次复制已被别的组件记为已提醒：不再冒气泡", ProactiveBubbleHost.message)
        assertNull("也不弹消息条", ClipboardLinkBar.target)
        assertEquals(a, ClipboardSchoolLink.lastAlerted(app)?.target)
    }

    @Test fun landedDeferredLaunchIsStillAcknowledgedAfterALaterCampusLaunchReplacesTheSuppression() {
        // 审核 #1131 五轮：A 已落地但结清被推迟（失焦），补结清前又来了校园启动 B。
        // A 的待结清项不能因抑制被 B 替换而丢失：剪贴板里仍是 A 时，回前台补结清后把 A 记为已提醒，不再为 A 提醒一遍。
        val a = link
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        var focused by mutableStateOf(true)
        var deferredChecks = 0
        var settledChecks = 0
        ClipboardSchoolLink.setEnabled(app, true)
        val holdA = ClipboardSchoolLink.suppressNextAlert(a)!!
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { true },
                        focused = { focused },
                        recheck = { context, hit ->
                            val result = com.xjtu.toolbox.browser.ClipboardSchoolLink.recheckPending(context, hit)
                            if (result == com.xjtu.toolbox.browser.PendingRecheck.Deferred) deferredChecks++ else settledChecks++
                            result
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                }
            }
        }
        pumpUntil { deferredChecks >= 1 }
        // A 已落地，但结清时窗口失焦：不读剪贴板，A 记为已落地待补结清
        compose.runOnIdle {
            assertTrue(ClipboardSchoolLink.markLaunchLanded(holdA))
            assertEquals(
                com.xjtu.toolbox.browser.LaunchSettlement.Deferred,
                ClipboardSchoolLink.commitSuppressedLaunch(app, a, holdA, canRead = { false }),
            )
        }
        // 补结清前又来了校园启动 B（尚未落地）：抑制换成 B，A 的待结清项进队列
        compose.runOnIdle { ClipboardSchoolLink.suppressNextAlert(b) }
        pumpFrames(rounds = 10)
        assertNull("A 还没补结清：不为刚打开的 A 再冒气泡", ProactiveBubbleHost.message)
        assertNull("也不弹消息条", ClipboardLinkBar.target)
        assertNull("A 还没补记成已提醒", ClipboardSchoolLink.lastAlerted(app))
        // 回到前台有焦点：这次扫描先把 A 补结清（记已提醒并解除 A 的待结清），A 不会再被当成没提醒过
        compose.runOnIdle { focused = false }
        pumpFrames()
        compose.runOnIdle { focused = true }
        pumpUntil { settledChecks >= 1 }
        assertEquals("A 补记成已提醒", a, ClipboardSchoolLink.lastAlerted(app)?.target)
        pumpFrames(rounds = 20)
        assertNull("A 已补记为提醒过：不再冒气泡", ProactiveBubbleHost.message)
        assertNull("也不弹消息条", ClipboardLinkBar.target)
    }

    // ── 审核 #1147（#1145 五轮遗留）：已落地待结清的旧启动只压它启动时那份复制，不能一直压着启动后重新复制的同一条 ──

    /**
     * 场景：A 已落地但扫描时探测失败（结清推迟，进待结清队列），随后 B 成为当前抑制；
     * 用户重新复制了同一条 A（时间戳晚于 A 的启动边界）。复核读到这份新复制时顺手把 A 的待结清结清（不补记这份新复制），
     * 气泡 / 消息条当场就能出来，不必等下一次切前后台。
     * 旧实现按地址压着：复核返回 Deferred 后一直挂在等抑制解除上，直到焦点变化才被放行。
     */
    private fun recopiedLinkIsNotHeldByAnOlderLandedPendingLaunch(bubbleSlotReady: Boolean) {
        val a = link
        val b = "https://ywtb.xjtu.edu.cn/main.html"
        clipboard.setPrimaryClip(ClipData.newPlainText("test", a))
        ClipboardSchoolLink.setEnabled(app, true)
        val holdA = ClipboardSchoolLink.suppressNextAlert(a)!!
        val freshStamp = holdA.launchStamp + 50L
        val fresh = ClipboardSnapshot(a, freshStamp)
        var rechecks = 0
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    ClipboardLinkWatcher(
                        bubbleSlotReady = { bubbleSlotReady },
                        focused = { true },
                        recheck = { context, hit ->
                            rechecks++
                            if (rechecks == 1) {
                                // 扫描已把剪贴板里那条当作待提醒；这里模拟扫描时探测失败 → A 已落地待补结清
                                assertTrue(ClipboardSchoolLink.markLaunchLanded(holdA))
                                assertEquals(
                                    com.xjtu.toolbox.browser.LaunchSettlement.Deferred,
                                    ClipboardSchoolLink.commitSuppressedLaunch(context, a, holdA, canRead = { false }) {
                                        com.xjtu.toolbox.browser.ClipboardProbe.Unreadable
                                    },
                                )
                                // 补结清前又来了校园启动 B：A 进待结清队列，B 成为当前抑制
                                ClipboardSchoolLink.suppressNextAlert(b)
                            }
                            // 复核在实时焦点下读到了重新复制的那份 A（时间戳晚于 A 的启动边界）
                            ClipboardSchoolLink.recheckPending(context, hit) { fresh }
                        },
                    )
                    ClipboardLinkBarHost(onOpen = { l -> ClipboardLinkBar.clear(); opened += l })
                }
            }
        }
        if (bubbleSlotReady) waitForClipboardBubble() else waitForBottomBar()
        assertTrue("复核至少走到第二次（换成新复制后重新复核）", rechecks >= 2)
        if (bubbleSlotReady) {
            assertEquals(expectedText, ProactiveBubbleHost.message?.text)
            assertNull("气泡位露着就不走消息条", ClipboardLinkBar.target)
        } else {
            assertEquals(a, ClipboardLinkBar.target)
            assertNull("不走气泡", ProactiveBubbleHost.message)
        }
        assertEquals("新复制被认领为已提醒", freshStamp, ClipboardSchoolLink.lastAlerted(app)?.stamp)
        assertFalse("A 的待结清已顺手结清：不再压着这份新复制", ClipboardSchoolLink.isSuppressedCopy(a, freshStamp))
        // B 还没落地，抑制仍在等它自己
        assertTrue("B 的抑制还在", ClipboardSchoolLink.isSuppressedCopy(b, holdA.launchStamp + 1L))
    }

    @Test fun recopiedLinkIsPresentedAsBubbleWithoutWaitingForAnotherFocusChange() {
        recopiedLinkIsNotHeldByAnOlderLandedPendingLaunch(bubbleSlotReady = true)
    }

    @Test fun recopiedLinkIsPresentedAsBottomBarWithoutWaitingForAnotherFocusChange() {
        recopiedLinkIsNotHeldByAnOlderLandedPendingLaunch(bubbleSlotReady = false)
    }
}
