package com.xjtu.toolbox.sports

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.testing.ComposeTestApplication
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.ui.components.LocalReducedEffects
import java.io.File
import kotlinx.datetime.LocalDate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
class SportsRunQueryUiTest {
    @get:Rule val compose = createComposeRule()
    private val start = LocalDate(2026, 9, 21)
    private val terms = listOf(SportsTerm("current", "2026~2027学年第一学期", true), SportsTerm("past", "2025~2026学年第二学期"))
    private val rows = (1..10).map { week ->
        val date = TermWeeks.dateOf(start, week, 1)
        val kind = if (week <= 6) SportsRunKind.A else SportsRunKind.B
        SportsRunRecord("row$week", "2026", date.toString(),
            listOf(SportsField("类型", "${kind.name} 类"), SportsField("项目", if (kind == SportsRunKind.A) "课外跑" else "晨练"),
                SportsField("有效次数", "4次 / 8.40公里")),
            kind, "2026年${date.month.ordinal + 1}月", "${date.month.ordinal + 1}月${date.day}日", 4, false)
    }
    private val schoolScore = SportsInformation("乐跑成绩",
        listOf(SportsField("累计次数", "40"), SportsField("B 类有效次数", "16")), SportsRunCounts(24, 16))

    private fun source(scoreFails: Boolean = false) = object : CampusSportsSource by CampusSportsViewModelTest.FakeSource() {
        override suspend fun runTerms(records: Boolean) = terms
        override suspend fun runScore(termId: String): SportsInformation {
            if (scoreFails) error("测试成绩不可用")
            return schoolScore
        }
        override suspend fun runRecords(termId: String, page: Int) = SportsRunRecords(emptyList(), rows, page, false)
        override suspend fun runRules() = SportsInformation("乐跑规则", listOf(
            SportsField("累计次数", "40"), SportsField("学期要求次数", "40"),
            SportsField("跑步须知", "按学校公布的时段与打卡要求完成乐跑。"),
            SportsField("跑步提示", "最终计次以学校返回的数据为准。"),
        ))
    }

    private fun content(dark: Boolean = false, fontScale: Float = 1f, scoreFails: Boolean = false): CampusSportsViewModel {
        val vm = CampusSportsViewModel(source(scoreFails)) { start }
        vm.open(SportsDestination.Run("current"))
        compose.setContent {
            MiuixTheme(controller = remember { ThemeController(colorSchemeMode = if (dark) ColorSchemeMode.Dark else ColorSchemeMode.Light) }) {
                // Robolectric cannot render Android's GPU mesh shadows.
                CompositionLocalProvider(LocalIsDarkTheme provides dark, LocalDensity provides Density(1f, fontScale),
                    LocalReducedEffects provides true) {
                    val savedStates = rememberSaveableStateHolder()
                    savedStates.SaveableStateProvider(if (vm.destination is SportsDestination.Run) "run" else vm.destination.toString()) {
                        SportsPageScaffold(vm, vm.destination, {})
                    }
                }
            }
        }
        compose.waitUntil(10_000) { vm.state.data is SportsPage.Run }
        return vm
    }

    private fun capture(name: String) {
        val file = File("build/reports/sports-ui/run-query-$name.png").apply { parentFile.mkdirs() }
        file.outputStream().use { compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun recordFiltersDefaultToAllAndMonthlySummariesOpenWithoutRemoteDetails() {
        val vm = content()
        compose.onNodeWithText("乐跑记录").performClick()
        compose.onNodeWithText("全部").assertIsSelected()
        compose.onNodeWithText("10 条记录").assertIsDisplayed()
        compose.onNodeWithText("11月23日").performScrollTo().performClick()
        compose.onNodeWithText("记录摘要").assertIsDisplayed()
        compose.onNode(hasText("晨练") and hasAnyAncestor(isDialog())).assertIsDisplayed()
        compose.onNodeWithText("关闭").performClick()
        assertTrue(vm.destination is SportsDestination.Run)
        compose.onNodeWithText("B 类记录").performScrollTo().performClick()
        compose.onNodeWithText("4 条记录").assertIsDisplayed()
        compose.onNodeWithText("全部月份").performClick()
        compose.onNode(hasText("2026年10月") and hasAnyAncestor(isDialog())).performClick()
        compose.onNodeWithText("没有符合筛选的记录").assertIsDisplayed()
        compose.onNodeWithText("清除筛选").performClick()
        compose.onNodeWithText("全部").assertIsSelected()
        compose.onNodeWithText("10 条记录").assertIsDisplayed()
        capture("records-light")
    }

    @Test fun changingTermClearsThePreviousTermFiltersAndRulesReturnToTheSameView() {
        val vm = content()
        compose.onNodeWithText("乐跑记录").performClick()
        compose.onNodeWithText("B 类记录").performClick()
        compose.onNodeWithContentDescription("切换学期").performClick()
        compose.onNodeWithText(terms.last().name).performClick()
        compose.waitUntil(10_000) { (vm.state.data as? SportsPage.Run)?.term == "past" }
        compose.onNodeWithText("全部").assertIsSelected()
        compose.onNodeWithText("B 类记录").performClick()
        compose.onNodeWithContentDescription("学校乐跑规则").performClick()
        compose.onNodeWithText("计次与进度").assertIsDisplayed()
        capture("rules-light")
        compose.onNodeWithContentDescription("返回").performClick()
        compose.onNode(hasText("乐跑记录") and isSelectable()).assertIsSelected()
        compose.onNodeWithText("B 类记录").assertIsSelected()
    }

    @Test fun failedScoreStillAllowsTheCompleteRecordsWorkflow() {
        content(scoreFails = true)
        compose.onNodeWithText("成绩暂未更新").assertIsDisplayed()
        compose.onNodeWithText("乐跑记录").performClick()
        compose.onNodeWithText("10 条记录").assertIsDisplayed()
        compose.onNodeWithText("11月23日").performScrollTo().performClick()
        compose.onNodeWithText("记录摘要").assertIsDisplayed()
    }

    @Test fun aFailedScoreRefreshDoesNotMisreportMatchedCountsAsAMismatch() {
        val page = SportsPage.Run(terms, "current", schoolScore,
            SportsRunRecords(emptyList(), rows, 1, false), start = start, scoreError = "合成成绩刷新失败")
        compose.setContent { MiuixTheme { SportsRunDashboard(page, today = LocalDate(2026, 12, 3)) } }
        compose.onNodeWithText("合成成绩刷新失败").assertExists()
        compose.onAllNodes(hasText("与学校统计不一致", substring = true)).assertCountEquals(0)
    }

    @Test fun unknownKindsOnlyAppearInAllAndABRecordsAreSortedTogetherByDate() {
        val unknown = SportsRunRecord("unknown", "", "", emptyList(), null, "2026年11月", "11月24日", null, false)
        val records = rows.reversed() + unknown
        val all = runRecordGroups(records, null, "", start)
        assertEquals("unknown", all.first().second.first().id)
        assertEquals(listOf("2026年11月", "2026年10月", "2026年9月"), all.map { it.first })
        assertEquals(4, runRecordGroups(records, SportsRunKind.B, "", start).sumOf { it.second.size })
        assertTrue(runRecordGroups(records, SportsRunKind.A, "2026年11月", start).isEmpty())
    }

    @Test fun recordsRemainChronologicalWhenTheTeachingCalendarIsUnavailable() {
        val olderA = SportsRunRecord("older-a", "", "", emptyList(), SportsRunKind.A, "11月", "1日", 1, false)
        val newerB = SportsRunRecord("newer-b", "", "", emptyList(), SportsRunKind.B, "11月", "23日", 1, false)
        val groups = runRecordGroups(listOf(olderA, newerB), null, "", null)
        assertEquals(listOf("newer-b", "older-a"), groups.single().second.map { it.id })
    }

    @Test fun explicitYearsKeepCrossYearRecordsChronologicalWithoutATeachingCalendar() {
        val older = SportsRunRecord("december", "", "", emptyList(), SportsRunKind.A, "2026年12月", "31日", 1, false)
        val newer = older.copy(id = "january", monthLabel = "2027年1月", dayLabel = "1日")
        assertEquals(listOf("january", "december"),
            runRecordGroups(listOf(older, newer), null, "", null).flatMap { it.second }.map { it.id })
        assertEquals(listOf("january", "december"),
            runRecordGroups(listOf(older.copy(monthLabel = "12月", dayLabel = "2026年12月31日"),
                newer.copy(monthLabel = "1月", dayLabel = "2027年1月1日")), null, "", null)
                .flatMap { it.second }.map { it.id })
    }

    @Test fun noCalendarSortIgnoresTimeAndWeekdaySuffixes() {
        val base = SportsRunRecord("day1", "", "", emptyList(), SportsRunKind.A, "2026年11月", "1日 23:30 星期日", 1, false)
        val records = listOf(base, base.copy(id = "day23", dayLabel = "23日（周一） 06:01"),
            base.copy(id = "day10", dayLabel = "周二 10日 08:25:01"))
        assertEquals(listOf("day23", "day10", "day1"),
            runRecordGroups(records, null, "", null).flatMap { it.second }.map { it.id })
    }

    @Test fun lightOverviewRendersTheProgressAndWeekCalendarWithoutOverflow() {
        content()
        compose.onNodeWithText("学期进度").assertIsDisplayed()
        capture("overview-light")
        compose.onNodeWithContentDescription("第1周，A类4次，B类0次").performScrollTo().assertIsDisplayed()
        capture("calendar-light")
    }

    @Test fun darkRecordsAndSummaryUseTheSameTheme() {
        content(dark = true)
        capture("overview-dark")
        compose.onNodeWithText("乐跑记录").performClick()
        capture("records-dark")
        compose.onNodeWithText("11月23日").performScrollTo().performClick()
        capture("summary-dark")
    }

    @Test fun largeFontTermCalendarAndLongRulesStayWithinTheViewport() {
        content(fontScale = 1.6f)
        val viewport = compose.onRoot().getUnclippedBoundsInRoot()
        compose.onNodeWithText(terms.first().name).assertIsDisplayed()
        val term = compose.onNodeWithText(terms.first().name).getUnclippedBoundsInRoot()
        assertTrue(term.left >= viewport.left && term.right <= viewport.right)
        capture("overview-large")
        compose.onNodeWithContentDescription("第14周，A类0次，B类0次").performScrollTo().assertIsDisplayed().performClick()
        capture("calendar-large")
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.onNodeWithContentDescription("学校乐跑规则").performClick()
        compose.onNodeWithText("跑步提示").performScrollTo().assertIsDisplayed()
        val hint = compose.onNodeWithText("最终计次以学校返回的数据为准。").getUnclippedBoundsInRoot()
        assertTrue(hint.left >= viewport.left && hint.right <= viewport.right)
        capture("rules-large")
    }
}
