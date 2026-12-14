package com.xjtu.toolbox.sports

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.testing.ComposeTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import kotlinx.datetime.LocalDate
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class CampusSportsUiTest {
    @get:Rule val compose = createComposeRule()

    // 课程组排在首页末尾，懒加载列表需先滚到它才会组合
    private fun scrollToCourses(): SemanticsNodeInteraction {
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("课程查询"))
        return compose.onNodeWithText("课程查询").performScrollTo()
    }

    @Test fun liveRunEntryLivesOnTheHomePageAndBackReturnsThere() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "live-run-return", {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithText("开始实时乐跑").performScrollTo().performClick()
        compose.onNodeWithTag("sports-run-web").assertExists()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("开始实时乐跑").assertExists()
        assertEquals(0, source.writes)
    }

    @Test fun liveRunEntryAndBackDoNotAnimateTheWebViewOverTheNativePage() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "live-run-motion", {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithText("开始实时乐跑").performScrollTo()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("开始实时乐跑").performClick()
            val entering = mutableListOf<Float>()
            repeat(24) { frame ->
                compose.mainClock.advanceTimeByFrame()
                val incoming = compose.onAllNodesWithTag("sports-run-web").fetchSemanticsNodes()
                if (incoming.size == 1) entering += incoming.single().boundsInRoot.left
                if (frame >= 2) {
                    compose.onNodeWithTag("sports-run-web").assertExists()
                    compose.onNodeWithText("开始实时乐跑").assertDoesNotExist()
                }
            }
            assertTrue(entering.toString(), entering.isNotEmpty() && entering.all { it == 0f })
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("返回").performClick()
            repeat(24) { frame ->
                compose.mainClock.advanceTimeByFrame()
                if (frame >= 2) {
                    compose.onNodeWithTag("sports-run-web").assertDoesNotExist()
                    compose.onNodeWithText("开始实时乐跑").assertExists()
                }
            }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun featureEntryAndBackAnimateInOppositeDirections() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "page-motion", {}, { _, _ -> }, {})
            }
        }
        scrollToCourses()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("课程查询").performClick()
            compose.mainClock.advanceTimeBy(32)
            compose.onNodeWithText("校园体育").assertExists()
            val entering = compose.onNodeWithText("我的课程").getUnclippedBoundsInRoot().left
            compose.mainClock.advanceTimeBy(96)
            assertTrue(compose.onNodeWithText("我的课程").getUnclippedBoundsInRoot().left < entering)
            compose.mainClock.advanceTimeBy(240)
            compose.onNodeWithText("校园体育").assertDoesNotExist()
            compose.onNodeWithText("我的课程").assertIsSelected()
            // Let transition completion and the toolbar's own motion settle before reversing.
            compose.mainClock.autoAdvance = true
            compose.waitForIdle()
            compose.mainClock.autoAdvance = false
            compose.onNodeWithContentDescription("返回").performClick()
            val leavingFrames = mutableListOf<Float>()
            var directoryOverlapped = false
            repeat(24) {
                compose.mainClock.advanceTimeByFrame()
                val courses = compose.onAllNodesWithText("我的课程").fetchSemanticsNodes()
                val directory = compose.onAllNodesWithText("课程查询").fetchSemanticsNodes()
                if (courses.isNotEmpty() && directory.isNotEmpty()) directoryOverlapped = true
                if (courses.size == 1) leavingFrames += courses.single().boundsInRoot.left
            }
            assertTrue(directoryOverlapped)
            assertTrue(leavingFrames.toString(), leavingFrames.size > 1 && leavingFrames.last() > leavingFrames.first())
            compose.onNodeWithText("我的课程").assertDoesNotExist()
            compose.onNodeWithText("课程查询").assertExists()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun courseClickDetailBackAndSectionSwitchComposeWithoutStaleDestinationCast() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "ui-regression", {}, { _, _ -> }, {})
            }
        }
        scrollToCourses().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("篮球").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("篮球").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("课程成绩").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("课程成绩").assertIsDisplayed()
        compose.onNodeWithText("篮球").assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("篮球").assertIsDisplayed()
        compose.onNodeWithText("我的课程").assertIsSelected()
        compose.onNodeWithText("收藏", useUnmergedTree = true).performScrollTo().performClick()
        compose.waitUntil(10_000) { source.courseLoads == 2 }
        compose.onNodeWithText("篮球").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("课程成绩").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("课程成绩").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("成绩").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(2, source.courseLoads)
    }

    @Test fun reenteringRunAndCoursesResetsToTheirFirstTabs() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "first-tabs", {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithText("成绩与记录").performScrollTo().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("乐跑记录").fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasText("乐跑成绩") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("乐跑记录") and isSelectable()).performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("B 类记录").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("B 类记录").performClick().assertIsSelected()
        compose.onNode(hasText("乐跑成绩") and isSelectable()).performClick()
        compose.onNode(hasText("乐跑记录") and isSelectable()).performClick()
        compose.onNodeWithText("B 类记录").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("成绩与记录").performScrollTo().performClick()
        compose.onNode(hasText("乐跑成绩") and isSelectable()).assertIsSelected()
        compose.onNode(hasText("乐跑记录") and isSelectable()).performClick()
        compose.onNodeWithText("全部").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        scrollToCourses().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("篮球").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("我的课程").assertIsSelected()
        compose.onNodeWithText("收藏").performScrollTo().performClick()
        compose.waitUntil(10_000) { source.courseLoads == 2 }
        compose.onNodeWithText("篮球").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("课程成绩").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("收藏").assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        scrollToCourses().performClick()
        compose.onNodeWithText("我的课程").assertIsSelected()
        assertEquals(2, source.courseLoads)
    }

    @Test fun reenteringStandardsResetsBothSelectorsToTheirFirstOptions() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "standards-first-tabs", {}, { _, _ -> }, {})
            }
        }
        compose.onNodeWithText("评分标准").performScrollTo().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("女生"))
        compose.onNodeWithText("女生").performScrollTo().performClick().assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("大三 / 大四"))
        compose.onNodeWithText("大三 / 大四").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("评分标准").performScrollTo().performClick()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("男生"))
        compose.onNodeWithText("男生").performScrollTo().assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("大一 / 大二"))
        compose.onNodeWithText("大一 / 大二").performScrollTo().assertIsSelected()
    }

    @Test fun tabSwitchKeepsTheToolbarAndSelectorsMountedWhileTheNewBodyLoads() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "stable-tab-frame", {}, { _, _ -> }, {})
            }
        }
        scrollToCourses().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("篮球").fetchSemanticsNodes().isNotEmpty() }
        val titleId = compose.onNodeWithText("体育课程").fetchSemanticsNode().id
        val tabId = compose.onNodeWithText("我的课程").fetchSemanticsNode().id
        source.courseWait = kotlinx.coroutines.CompletableDeferred()
        compose.onNodeWithText("收藏").performScrollTo().performClick()
        compose.waitUntil(10_000) { source.courseLoads == 2 }
        compose.onNodeWithText("收藏").assertIsSelected()
        assertEquals(titleId, compose.onNodeWithText("体育课程").fetchSemanticsNode().id)
        assertEquals(tabId, compose.onNodeWithText("我的课程").fetchSemanticsNode().id)
        compose.onNodeWithText("篮球").assertDoesNotExist()
        compose.onNodeWithContentDescription("正在加载体育栏目").assertIsDisplayed()
        compose.onNodeWithText("刷新").assertDoesNotExist()
        compose.runOnIdle { source.courseWait!!.complete(Unit) }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("篮球").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("我的课程").performScrollTo().performClick()
        compose.onNodeWithText("我的课程").assertIsSelected()
        compose.onNodeWithText("篮球").assertIsDisplayed()
        compose.onNodeWithContentDescription("正在加载体育栏目").assertDoesNotExist()
        assertEquals(2, source.courseLoads)
    }

    @Test fun categoryChipsKeepDatesScrollableAtLargeFont() {
        val labels = listOf("2026-11-28", "2026-11-29", "2026-11-30", "2026-12-01")
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    var selected by remember { mutableIntStateOf(0) }
                    Column(Modifier.padding(horizontal = 16.dp)) { SportsFilters(labels, selected) { selected = it } }
                }
            }
        }
        labels.forEach { label ->
            compose.onNodeWithText(label).performScrollTo().performClick().assertIsDisplayed()
            compose.onNodeWithText(label).assertIsSelected()
            val bounds = compose.onNodeWithText(label).getUnclippedBoundsInRoot()
            val viewport = compose.onRoot().getUnclippedBoundsInRoot()
            assertTrue("Long chip must wrap within the viewport", bounds.right - bounds.left <= viewport.right - viewport.left)
        }
    }

    @Test fun standardsStayNativeAndAvailableEvenWhenSchoolMenuFails() {
        val source = object : CampusSportsSource by CampusSportsViewModelTest.FakeSource() {
            override suspend fun fitnessModules(): List<SportsFitnessModule> = error("学校菜单暂不可用")
        }
        var opened = 0
        compose.setContent {
            MiuixTheme {
                CampusSportsScreen(source, object : FitnessSource {
                    override suspend fun years() = emptyList<FitnessYear>()
                    override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                }, "native-standards", {}, { _, _ -> }, { opened++ })
            }
        }
        compose.onNodeWithText("评分标准").performScrollTo().performClick()
        compose.onNodeWithText("各项目权重").performScrollTo().assertIsDisplayed()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("女生"))
        compose.onNodeWithText("女生").performScrollTo().performClick().assertIsSelected()
        compose.onNode(hasScrollToIndexAction()).performScrollToNode(hasText("大三 / 大四"))
        compose.onNodeWithText("大三 / 大四").performScrollTo().performClick().assertIsSelected()
        compose.onNodeWithText("≤ 2:26").performScrollTo().assertIsDisplayed()
        assertEquals(0, opened)
    }

    @Test fun forecastDoesNotAssumeZeroRunsWhenRecordsAreMissing() {
        val page = SportsPage.Run(listOf(SportsTerm("ui-forecast", "测试学期")), "ui-forecast",
            SportsInformation("成绩", emptyList(), SportsRunCounts(39, 0)), null, "记录读取失败", start = LocalDate(2026, 9, 7))
        compose.setContent {
            MiuixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SportsRunDashboard(page, LocalDate(2026, 12, 13))
                }
            }
        }
        compose.onNodeWithText("需核对本周记录").performScrollTo().assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.onNodeWithText("记录读取失败")
            .performScrollTo().assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun combinedCountDistanceLabelsFillTheCalendarAndShowExactRemainingQuota() {
        val start = LocalDate(2026, 9, 14)
        val dates = (1..10).flatMap { week -> (1..3).map { day -> TermWeeks.dateOf(start, week, day) } } +
            listOf(LocalDate(2026, 11, 30), LocalDate(2026, 12, 1))
        val rows = dates.mapIndexed { index, date ->
            SportsRunRecord("$index", "", "", listOf(SportsField("有效次数", "1次/2.32公里")),
                SportsRunKind.A, "2026年${date.month.ordinal + 1}月", "${date.month.ordinal + 1}月${date.day}日",
                sportsRunRecordCount("1次/2.32公里"), false)
        }
        val page = SportsPage.Run(emptyList(), "combined",
            SportsInformation("成绩", emptyList(), SportsRunCounts(32, 0)), SportsRunRecords(emptyList(), rows, 1, false), start = start)
        compose.setContent {
            MiuixTheme { Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                SportsRunDashboard(page, LocalDate(2026, 12, 1))
            } }
        }
        compose.onNodeWithText("本周已计入 2 次", substring = true).assertIsDisplayed()
        compose.onNodeWithText("10 次").assertIsDisplayed()
        compose.onNodeWithText("42 分").assertIsDisplayed()
        compose.onNodeWithContentDescription("第12周，A类2次，B类0次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("A 类 2 次 · B 类 0 次 · 2 分").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("记录校对").assertDoesNotExist()
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "count-distance-calendar.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun unfinishedPaginationKeepsKnownWeeksButDoesNotConfirmThisWeekEvenWhenTotalsMatch() {
        val start = LocalDate(2026, 9, 7)
        val records = SportsRunRecords(emptyList(), (1..13).map { week ->
            SportsRunRecord("past$week", "", "", emptyList(), SportsRunKind.A,
                dayLabel = TermWeeks.dateOf(start, week, 1).toString(), count = 3, detailAvailable = false)
        }, 1, true)
        val page = SportsPage.Run(emptyList(), "paged",
            SportsInformation("成绩", emptyList(), SportsRunCounts(39, 0)), records, start = start)
        compose.setContent {
            MiuixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SportsRunDashboard(page, LocalDate(2026, 12, 13))
                }
            }
        }
        compose.onNodeWithText("需核对本周记录").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("0–4 次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("本周已计入 0 次", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("第1周，已读取A类3次，B类0次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第14周，记录待同步").performScrollTo().assertIsDisplayed()
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "unfinished-record-calendar.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithText("记录校对").performScrollTo().performClick()
        compose.onNode(hasText("记录尚未加载完整") and hasAnyAncestor(isDialog())).assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun failedRecordRefreshKeepsKnownWeeksWithoutConfirmingTheCurrentQuota() {
        val start = LocalDate(2026, 9, 7)
        val records = SportsRunRecords(emptyList(), (1..13).map { week ->
            SportsRunRecord("past$week", "", "", emptyList(), SportsRunKind.A,
                dayLabel = TermWeeks.dateOf(start, week, 1).toString(), count = 3, detailAvailable = false)
        }, 1, false)
        var page by mutableStateOf(SportsPage.Run(emptyList(), "refresh",
            SportsInformation("成绩", emptyList(), SportsRunCounts(39, 0)), records, start = start))
        compose.setContent {
            MiuixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SportsRunDashboard(page, LocalDate(2026, 12, 13))
                }
            }
        }
        compose.onNodeWithText("本周已计入 0 次", substring = true).performScrollTo().assertIsDisplayed()
        compose.runOnIdle { page = page.copy(recordsError = "记录读取失败") }
        compose.onNodeWithText("本周已计入 0 次", substring = true).assertDoesNotExist()
        compose.onNodeWithText("需核对本周记录").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第1周，已读取A类3次，B类0次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第14周，记录待同步").performScrollTo().assertIsDisplayed()
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "failed-refresh-calendar.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        compose.onNodeWithText("记录校对").performScrollTo().performClick()
        compose.onNode(hasText("记录尚未更新完整") and hasAnyAncestor(isDialog())).assertIsDisplayed()
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun donutAndAutomaticallyPopulatedCalendarRenderTogether() {
        val start = LocalDate(2026, 9, 21)
        val rows = (1..10).map { week ->
            SportsRunRecord("week$week", "", "", emptyList(), if (week <= 6) SportsRunKind.A else SportsRunKind.B,
                dayLabel = TermWeeks.dateOf(start, week, 1).toString(), count = 4, detailAvailable = false)
        }
        val page = SportsPage.Run(listOf(SportsTerm("term", "2026~2027学年上学期")), "term",
            SportsInformation("成绩", emptyList(), SportsRunCounts(24, 16)),
            SportsRunRecords(emptyList(), rows, 1, false), start = start)
        // A stale manual date from an older APK must have no effect on the supplied 日程 date.
        RuntimeEnvironment.getApplication()
            .getSharedPreferences("sports_planning${AccountContext.suffixFor(AccountContext.activeAccountId)}", 0)
            .edit().putString("start_term", "2026-01-05").commit()
        compose.setContent {
            MiuixTheme { Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                SportsRunDashboard(page, LocalDate(2026, 12, 1))
            } }
        }
        compose.onNode(hasText("第 11 周 · ", substring = true) and hasText("截止 2026-12-27", substring = true)).assertIsDisplayed()
        val chart = compose.onNodeWithContentDescription("乐跑环形统计，A类24次，B类16次，32分，目标40分")
        val status = compose.onNodeWithText("仍可达标")
        chart.assertIsDisplayed()
        status.assertIsDisplayed()
        assertTrue(chart.getUnclippedBoundsInRoot().right <= status.getUnclippedBoundsInRoot().left)
        compose.onNodeWithContentDescription("第1周，A类4次，B类0次").assertIsDisplayed()
        compose.onNodeWithContentDescription("第7周，A类0次，B类4次").assertIsDisplayed()
        compose.onNodeWithText("第 1 周周一").assertDoesNotExist()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "donut-calendar.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun partialRecordsStillPopulateWeekCalendarWithoutManualInput() {
        val term = "ui-partial-calendar"
        val records = SportsRunRecords(emptyList(), listOf(
            SportsRunRecord("a", "", "", emptyList(), SportsRunKind.A, "11月", "30日", 3, false),
            SportsRunRecord("b", "", "", emptyList(), SportsRunKind.B, "12月", "1日", 1, false),
        ), 1, false)
        val page = SportsPage.Run(listOf(SportsTerm(term, "测试学期")), term,
            SportsInformation("成绩", emptyList(), SportsRunCounts(10, 2)), records, start = LocalDate(2026, 9, 7))
        compose.setContent {
            MiuixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SportsRunDashboard(page, LocalDate(2026, 12, 1))
                }
            }
        }
        compose.onNodeWithText("本周已读取 4 次", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("4 次").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第13周，已读取A类3次，B类1次").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("已读取 A 类 3 次 · B 类 1 次 · 3.5 分").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("第2周，记录待同步").performScrollTo().assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "partial-week-calendar.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun largeFontDonutStacksStatusAndKeepsTextInsideThePage() {
        val page = SportsPage.Run(emptyList(), "large", SportsInformation("成绩", emptyList(), SportsRunCounts(24, 16)),
            null, start = LocalDate(2026, 9, 21))
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    Column(Modifier.padding(16.dp).verticalScroll(rememberScrollState())) {
                        SportsRunDashboard(page, LocalDate(2026, 12, 1))
                    }
                }
            }
        }
        val ring = compose.onNodeWithContentDescription("乐跑环形统计，A类24次，B类16次，32分，目标40分").getUnclippedBoundsInRoot()
        val status = compose.onNodeWithText("仍可达标").getUnclippedBoundsInRoot()
        val viewport = compose.onRoot().getUnclippedBoundsInRoot()
        assertTrue(ring.bottom <= status.top)
        listOf("A 类 24 次", "B 类 16 次", "32 分", "仍可达标").forEach { text ->
            val bounds = compose.onNodeWithText(text).getUnclippedBoundsInRoot()
            assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
        }
        val output = java.io.File("build/reports/sports-ui").apply { mkdirs() }
        java.io.File(output, "donut-large-font.png").outputStream().use {
            compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    @Test fun sportsDirectoryOpensTheFunctionDirectlyAtLargeFont() {
        val source = CampusSportsViewModelTest.FakeSource()
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.6f)) {
                    CampusSportsScreen(source, object : FitnessSource {
                        override suspend fun years() = emptyList<FitnessYear>()
                        override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                    }, "ui-directory", {}, { _, _ -> }, {})
                }
            }
        }
        compose.onNodeWithText("开始实时乐跑").assertIsDisplayed()
        compose.onNodeWithText("评分标准").performScrollTo().assertIsDisplayed()
        val bounds = compose.onNodeWithText("评分标准").getUnclippedBoundsInRoot()
        val viewport = compose.onRoot().getUnclippedBoundsInRoot()
        assertTrue(bounds.left >= viewport.left && bounds.right <= viewport.right)
        compose.onNodeWithText("评分标准").performClick()
        compose.onNodeWithText("各项目权重").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNodeWithText("评分标准").performScrollTo().assertIsDisplayed()
        assertEquals(0, source.courseLoads)
    }

    @Test fun forecastUpdatesThisWeekAutomaticallyFromRefreshedABRecords() {
        val start = LocalDate(2026, 9, 7)
        val term = "ui-auto-forecast"
        fun records(currentA: Int, currentB: Int): SportsRunRecords {
            var remaining = 38 - currentA
            val rows = (1..13).mapNotNull { week ->
                val count = minOf(remaining, 4)
                remaining -= count
                if (count == 0) null else SportsRunRecord("a$week", "", "", emptyList(), SportsRunKind.A,
                    dayLabel = TermWeeks.dateOf(start, week, 1).toString(), count = count, detailAvailable = false)
            } + listOf(
                SportsRunRecord("currentA", "", "", emptyList(), SportsRunKind.A,
                    dayLabel = "2026-12-13", count = currentA, detailAvailable = false),
                SportsRunRecord("currentB", "", "", emptyList(), SportsRunKind.B,
                    dayLabel = "2026-12-13", count = currentB, detailAvailable = false),
            )
            return SportsRunRecords(emptyList(), rows, 1, false)
        }
        var page by mutableStateOf(SportsPage.Run(listOf(SportsTerm(term, "测试学期")), term,
            SportsInformation("成绩", emptyList(), SportsRunCounts(38, 2)), records(1, 2), start = start))
        compose.setContent {
            MiuixTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    SportsRunDashboard(page, LocalDate(2026, 12, 13))
                }
            }
        }
        compose.onNodeWithText("本周已计入 3 次", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("仍可达标").performScrollTo().assertIsDisplayed()
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
        compose.runOnIdle { page = page.copy(records = records(2, 2)) }
        compose.onNodeWithText("本周已计入 4 次", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("剩余次数不够达标").performScrollTo().assertIsDisplayed()
    }

    @Test fun longCourseConfirmationKeepsCancelAndConfirmVisible() {
        val source = CampusSportsViewModelTest.FakeSource()
        source.detail = source.detail.copy(buttonDescription = "请阅读学校课程办理说明。\n".repeat(80), requiresPassCode = false)
        compose.setContent {
            MiuixTheme {
                CompositionLocalProvider(LocalDensity provides Density(1f, 1.5f)) {
                    CampusSportsScreen(source, object : FitnessSource {
                        override suspend fun years() = emptyList<FitnessYear>()
                        override suspend fun score(yearNum: String): FitnessScore = error("Unexpected score")
                    }, "dialog-regression", {}, { _, _ -> }, {})
                }
            }
        }
        scrollToCourses().performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("篮球").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("篮球").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("加入课程").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("加入课程").performScrollTo().performClick()
        compose.onNodeWithText("取消").assertIsDisplayed()
        compose.onNodeWithText("确认").assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, source.writes)
    }
}
