package com.xjtu.toolbox.browser

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 「校园链接」功能页（#1056）的界面行为：两件并列的事各一张卡——「默认打开校园链接」与「自动识别剪贴板」，
 * 最下面是辅助入口「粘贴链接，直接打开」。粘贴链接直接打开，未授权时轻提示；
 * 默认打开卡常显效果说明与去系统设置按钮，开启步骤、厂商差异、开关打不开的排查收在同一张卡里默认折叠；
 * 剪贴板卡有自己的开关（默认关），拨动只改这一件事，不碰系统授权状态。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class SchoolLinksScreenUiTest {
    @get:Rule val compose = createComposeRule()

    private val briefs = mutableListOf<String>()

    @Before fun captureBriefs() { BriefMessages.sink = { briefs += it } }
    @After fun releaseBriefs() { BriefMessages.sink = null }

    private fun setScreen(
        summary: SchoolLinksSummary,
        onOpen: (String) -> Unit = {},
        onSettings: () -> Unit = {},
        clipboardEnabled: Boolean = false,
        onClipboardChange: (Boolean) -> Unit = {},
    ) {
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    SchoolLinksScreen(
                        onBack = {},
                        onOpen = onOpen,
                        stateReader = { summary },
                        settingsOpener = { onSettings(); true },
                        clipboardEnabled = clipboardEnabled,
                        onClipboardEnabledChange = onClipboardChange,
                    )
                }
            }
        }
    }

    private fun typeLink(text: String) {
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput(text)
    }

    @Test fun invalidInputShowsInlineErrorAndDoesNotOpen() {
        val opened = mutableListOf<String>()
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2), onOpen = { opened += it })
        compose.onNodeWithText("粘贴链接，直接打开").assertIsDisplayed()
        typeLink("https://example.com/")
        compose.onNodeWithText("打开链接").performScrollTo().performClick()
        compose.onNodeWithText("只支持 xjtu.edu.cn 的校园链接（含子域名）").assertIsDisplayed()
        assertTrue(opened.isEmpty())
        assertTrue(briefs.isEmpty())
    }

    @Test fun validSchoolLinkOpensAndUndelegatedStateGivesBriefHint() {
        val opened = mutableListOf<String>()
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2), onOpen = { opened += it })
        typeLink("jwxt.xjtu.edu.cn/cjcx?xq=1")
        compose.onNodeWithText("打开链接").performScrollTo().performClick()
        assertEquals(listOf("https://jwxt.xjtu.edu.cn/cjcx?xq=1"), opened)
        // 未授权：轻提示去哪儿开，但不拦着打开
        assertEquals(1, briefs.size)
        assertTrue(briefs.single().contains("去系统设置"))
    }

    @Test fun httpSchoolLinkIsUpgradedToHttpsWhenOpenedFromInput() {
        val opened = mutableListOf<String>()
        setScreen(SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2), onOpen = { opened += it })
        typeLink("http://jwxt.xjtu.edu.cn/cjcx?xq=1")
        compose.onNodeWithText("打开链接").performScrollTo().performClick()
        // http 的学校链接也接受，但交给内置浏览器的已是 https 地址
        assertEquals(listOf("https://jwxt.xjtu.edu.cn/cjcx?xq=1"), opened)
    }

    @Test fun activeStateOpensWithoutHint() {
        val opened = mutableListOf<String>()
        setScreen(SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2), onOpen = { opened += it })
        compose.onNodeWithText("已设为默认打开").assertIsDisplayed()
        typeLink("https://ywtb.xjtu.edu.cn/")
        compose.onNodeWithText("打开链接").performScrollTo().performClick()
        assertEquals(listOf("https://ywtb.xjtu.edu.cn/"), opened)
        assertTrue(briefs.isEmpty())
    }

    @Test fun inactiveStateShowsShortStatusAndEffectInsideTheStatusCard() {
        var settings = 0
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2), onSettings = { settings++ })
        compose.onNodeWithText("还没开启").assertExists()
        // 功能效果直接写在状态卡里，不再单开「开启后会怎样」卡片
        compose.onNodeWithText(SCHOOL_LINKS_EFFECT).assertExists()
        // 旧的「先关闭其他应用的『打开支持的链接』」口径已更正，不能再出现
        compose.onAllNodesWithText("关闭其他应用", substring = true).assertCountEquals(0)
        compose.onNodeWithText("去系统设置开启").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(1, settings) }
    }

    @Test fun detailsAreCollapsedByDefaultAndExpandOnTap() {
        setScreen(SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2))
        // 三个折叠项标题常显，内容默认不出现；也不再有三张独立的说明卡片
        listOf("怎么开启", "不同手机的入口和叫法", SCHOOL_LINKS_TROUBLESHOOT_TITLE).forEach {
            compose.onNodeWithText(it).performScrollTo().assertExists()
        }
        compose.onAllNodesWithText("开启后会怎样").assertCountEquals(0)
        compose.onAllNodesWithText("点上面的按钮进入系统设置。").assertCountEquals(0)
        compose.onAllNodesWithText("三星（One UI）").assertCountEquals(0)
        compose.onAllNodesWithText(SCHOOL_LINKS_TROUBLESHOOT_BODY).assertCountEquals(0)

        // 点开「怎么开启」只展开它自己
        compose.onNodeWithText("怎么开启").performScrollTo().performClick()
        compose.onNodeWithText("点上面的按钮进入系统设置。").performScrollTo().assertExists()
        compose.onAllNodesWithText("三星（One UI）").assertCountEquals(0)
        // 再点收起
        compose.onNodeWithText("怎么开启").performScrollTo().performClick()
        compose.onAllNodesWithText("点上面的按钮进入系统设置。").assertCountEquals(0)

        // 点开「不同手机的入口和叫法」：各厂商行出现
        compose.onNodeWithText("不同手机的入口和叫法").performScrollTo().performClick()
        listOf("三星（One UI）", "小米 / 红米", "华为", "OPPO / 一加 / realme", "vivo / iQOO").forEach {
            compose.onNodeWithText(it).performScrollTo().assertExists()
        }
        // 点开排查项：口径是「其他应用选过域名不会让开关打不开」
        compose.onNodeWithText(SCHOOL_LINKS_TROUBLESHOOT_TITLE).performScrollTo().performClick()
        compose.onNodeWithText(SCHOOL_LINKS_TROUBLESHOOT_BODY).performScrollTo().assertExists()
    }

    @Test fun enableStepsRequireApprovingTheSchoolDomainsNotJustTheMasterSwitch() {
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2))
        compose.onNodeWithText("怎么开启").performScrollTo().performClick()
        // 只开总开关不会生效：必须把 xjtu.edu.cn 与 *.xjtu.edu.cn 逐条批准，状态才可能变成「已设为默认打开」
        compose.onNodeWithText("把 xjtu.edu.cn 和 *.xjtu.edu.cn 都交给岱宗盒子；只开总开关不够。").performScrollTo().assertExists()
        compose.onNodeWithText("返回本页，状态会自动刷新。").performScrollTo().assertExists()
    }

    // ── 两件并列的事：默认打开 / 自动识别剪贴板，各自一张卡、标题写明 ──

    @Test fun pageTitleAndTwoParallelCardsHaveClearTitles() {
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2))
        // 功能页改名「校园链接」
        compose.onNodeWithText("校园链接").assertIsDisplayed()
        compose.onNodeWithText("默认打开校园链接").assertIsDisplayed()
        // 剪贴板卡在首屏下面，要滚一下才看得到；存在与顺序都检查
        compose.onNodeWithText("自动识别剪贴板").assertExists()
        // 旧的模糊标题与旧功能名不再出现
        compose.onAllNodesWithText("学校链接").assertCountEquals(0)
        compose.onAllNodesWithText("当前状态").assertCountEquals(0)
        // 版式：输入框在最顶端，下面两张卡依次是「默认打开校园链接」「自动识别剪贴板」
        // 用布局位置（positionInRoot）比较先后：剪贴板卡在首屏外，bounds 会被裁剪
        val input = compose.onNode(hasSetTextAction()).fetchSemanticsNode().positionInRoot.y
        val defaultOpen = compose.onNodeWithText("默认打开校园链接").fetchSemanticsNode().positionInRoot.y
        val clipboard = compose.onNodeWithText("自动识别剪贴板").fetchSemanticsNode().positionInRoot.y
        val paste = compose.onNodeWithText("粘贴链接，直接打开").fetchSemanticsNode().positionInRoot.y
        assertTrue("输入框在最顶端（在粘贴卡标题下面）", paste < input)
        assertTrue("输入框在两张卡上面", input < defaultOpen)
        assertTrue("默认打开卡在剪贴板卡上面", defaultOpen < clipboard)
    }

    @Test fun clipboardToggleDefaultsOffAndOnlyTogglesClipboardRecognition() {
        val changes = mutableListOf<Boolean>()
        var settings = 0
        setScreen(SchoolLinksSummary(SchoolLinksStatus.INACTIVE, 0, 2), onSettings = { settings++ }, onClipboardChange = { changes += it })
        // 开关默认关，说明写的是关闭时的口径
        compose.onNodeWithContentDescription("自动识别剪贴板").performScrollTo().assertIsOff()
        compose.onNodeWithText(CLIPBOARD_LINK_EFFECT_OFF).assertExists()
        compose.onAllNodesWithText(CLIPBOARD_LINK_EFFECT_ON).assertCountEquals(0)
        // 打开：只回调剪贴板开关，不去系统设置、不改授权状态
        compose.onNodeWithContentDescription("自动识别剪贴板").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(true), changes) }
        assertEquals(0, settings)
        // 剪贴板卡不显示默认打开的授权状态，也不混进「还没开启」的状态卡
        compose.onNodeWithText(CLIPBOARD_LINK_EFFECT).assertExists()
        compose.onNodeWithText("还没开启").assertExists()
    }

    @Test fun clipboardToggleReflectsEnabledState() {
        val changes = mutableListOf<Boolean>()
        setScreen(SchoolLinksSummary(SchoolLinksStatus.ACTIVE, 2, 2), clipboardEnabled = true, onClipboardChange = { changes += it })
        compose.onNodeWithContentDescription("自动识别剪贴板").performScrollTo().assertIsOn()
        compose.onNodeWithText(CLIPBOARD_LINK_EFFECT_ON).assertExists()
        compose.onAllNodesWithText(CLIPBOARD_LINK_EFFECT_OFF).assertCountEquals(0)
        compose.onNodeWithContentDescription("自动识别剪贴板").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf(false), changes) }
        // 两个开关互不影响：剪贴板关着时默认打开照样显示已生效
        compose.onNodeWithText("已设为默认打开").assertExists()
    }
}
