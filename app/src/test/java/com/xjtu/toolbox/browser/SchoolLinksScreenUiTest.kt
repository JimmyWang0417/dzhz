package com.xjtu.toolbox.browser

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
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
 * 「学校链接」功能页（#1056）的界面行为：一个输入框 + 状态卡；粘贴链接直接打开，未授权时轻提示；
 * 状态卡常显效果说明与去系统设置按钮，开启步骤、厂商差异、开关打不开的排查收在同一张卡里默认折叠。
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
    ) {
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalReducedEffects provides true) {
                    SchoolLinksScreen(
                        onBack = {},
                        onOpen = onOpen,
                        stateReader = { summary },
                        settingsOpener = { onSettings(); true },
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
        compose.onNodeWithText("只支持 xjtu.edu.cn 的学校链接（含子域名）").assertIsDisplayed()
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
}
