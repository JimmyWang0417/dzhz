package com.xjtu.toolbox.termreport

import io.github.dzhz.ui.nav.TabPageTransition
import io.github.dzhz.ui.nav.barePage
import io.github.dzhz.ui.nav.PageHost
import io.github.dzhz.ui.nav.pageStackOf
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.util.AppJson
import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
class TermReportNavigationTest {
    @get:Rule val compose = createComposeRule()

    /** 顶栏胶囊里「还没读到…」那个图标的描述里还列着成绩。 */
    private val missingScores = SemanticsMatcher("缺成绩") { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith("还没读到") && "成绩" in it }
    }

    /**
     * 报告生成和学期列表重算会多次查询校历。这里验证本地回填，使用用例预置的学期，
     * OkHttp 按连接地址选代理，传给选择器的地址可能只带站点根路径。
     * 只拦校历所在的 HTTPS 站点及校历请求，退出时恢复原选择器。
     */
    private fun withOfflineCalendar(test: () -> Unit) {
        val previous = ProxySelector.getDefault()
        val offline = object : ProxySelector() {
            override fun select(uri: URI?): List<Proxy> {
                if (uri?.scheme == "https" && uri.host == "workflow.xjtu.edu.cn" &&
                    (uri.path == "/" || uri.path == "/selectpage/site/calendar/getData")
                ) {
                    // 选代理时抛 IOException 会让 OkHttp 5 重试同一路由。让 knownTerms 直接使用预置学期。
                    error("offline calendar fixture")
                }
                return previous?.select(uri) ?: listOf(Proxy.NO_PROXY)
            }

            override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
                previous?.connectFailed(uri, sa, ioe)
            }
        }
        try {
            ProxySelector.setDefault(offline)
            test()
        } finally {
            ProxySelector.setDefault(previous)
        }
    }

    @Test
    fun returningBeforeScoresAreCachedRefreshesTheViewerAndPreservesTheArchive() = withOfflineCalendar {
        val context = RuntimeEnvironment.getApplication()
        initAndroidPlatform(context)
        val account = AccountContext.activeAccountId
        val env = AndroidTermReportEnv(context)
        val term = KnownTerm("2018-2019-1", "测试学期", "2018-09-03", "2019-01-06", 18)
        val later = KnownTerm("2018-2019-2", "后续学期", "2019-02-25", "2019-06-30", 18)
        keyValueStore("term_report_terms").putString("terms", AppJson.encodeToString(listOf(term, later)))
        val originalHtml = "<html>旧报告中的校园卡流水</html>"
        val originalMeta = TermReportMeta("旧报告", "¥200")
        TermReportStore.save(env, term.code, originalHtml, originalMeta)
        val stack = pageStackOf(AppRoute.TermReport)
        val goBack = { stack.removeAt(stack.lastIndex); Unit }

        compose.setContent {
            DzhzTheme {
                PageHost(stack, goBack) {
                    barePage<AppRoute.TermReport>(TabPageTransition) {
                        TermReportScreen(rememberAndroidReportHost(), onBack = {}, onNavigate = { stack.add(it) })
                    }
                    barePage<AppRoute.JwappScore>(TabPageTransition) {
                        BasicText("返回学期总结", Modifier.clickable(onClick = goBack))
                    }
                }
            }
        }

        // 第一次进手账先看使用说明，同意以后才能往下点
        compose.waitUntil(5_000) { compose.onAllNodesWithText("同意并继续").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("同意并继续").performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("同意并继续").fetchSemanticsNodes().isEmpty() }
        // 学期查完，上面会多出一张卡和一行往期。等它们排好再滚，不然滚完到点下去之间那一行被顶走，点了个空
        compose.waitUntil(10_000) { compose.onAllNodesWithText("打开手账").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText(termLabel(term.code)).performScrollTo().performClick()
        // 缺数据的入口收在顶栏胶囊的小图标里，点开才有「去加载」
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("还没读到", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("还没读到", substring = true).performClick()
        compose.waitUntil(5_000) { compose.onAllNodesWithText("去加载成绩").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("去加载成绩").performClick()
        compose.onNodeWithText("返回学期总结").assertExists()
        val refresh = "刷新一下，补上新出的成绩"
        // 返回后只轮询成绩缓存 2.5 秒。先逐帧推进到查看器恢复，等测试写完缓存再继续计时。
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("返回学期总结").performClick()
            compose.waitUntil(5_000) {
                compose.mainClock.advanceTimeByFrame()
                compose.onAllNodes(missingScores).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodesWithContentDescription(refresh).fetchSemanticsNodes().any {
                        it.config.contains(SemanticsProperties.Disabled)
                    }
            }
            compose.onNodeWithContentDescription(refresh).assertIsNotEnabled()
            runBlocking {
                StoreJwappScoreCache(env.cache(account)).write(listOf(
                    TermScore(term.code, scoreList = listOf(
                        ScoreItem(courseName = "回填成绩", score = "95", scoreValue = 95.0, coursePoint = 3.0),
                    )),
                ))
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }

        compose.waitUntil(10_000) {
            compose.onAllNodes(missingScores).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithText("正在刷新报告", substring = true).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithContentDescription(refresh).assertIsEnabled()
        compose.onNodeWithText("往期总结").assertDoesNotExist()
        assertEquals(originalHtml, TermReportStore.load(env, term.code))
        assertEquals(originalMeta, TermReportStore.meta(env, term.code))
    }

    @Test
    fun fillDialogShowsOverallProgressAndKeepsCancelAvailableAfterSkipping() {
        val skipping = mutableStateOf(false)
        var cancelled = false
        compose.setContent {
            DzhzTheme {
                FillOverlay(
                    steps = listOf(FillStep("grades", "成绩", FillState.DONE), FillStep("fitness", "体测", FillState.RUNNING)),
                    skipping = skipping.value,
                    onSkip = { skipping.value = true },
                    onCancel = { cancelled = true },
                )
            }
        }
        compose.onNodeWithText("正在读取体测…  1/2").assertExists()
        compose.onNodeWithText("跳过补齐").performClick()
        compose.onNodeWithText("正在整理报告…  1/2").assertExists()
        compose.onNodeWithText("跳过补齐").assertIsNotEnabled()
        compose.onNodeWithText("取消").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(true, cancelled) }
    }
}
