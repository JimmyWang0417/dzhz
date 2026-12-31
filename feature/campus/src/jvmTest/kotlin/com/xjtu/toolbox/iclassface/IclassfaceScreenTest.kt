package com.xjtu.toolbox.iclassface

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class IclassfaceScreenTest {
    @Test
    fun datePickerButtonDoesNotOverlapDayStripAndRecordsRenderTimeline() {
        verifyYesterdaySelection(
            today = LocalDate(2026, 12, 15),
            expectedYesterday = LocalDate(2026, 12, 14),
            expectedInitialMonth = "2026-12",
            expectedYesterdayMonth = "2026-12",
            crossMonth = false,
        )
    }

    @Test
    fun crossYearFirstOfMonthCanSelectYesterdayInPreviousMonth() {
        verifyYesterdaySelection(
            today = LocalDate(2027, 1, 1),
            expectedYesterday = LocalDate(2026, 12, 31),
            expectedInitialMonth = "2027-01",
            expectedYesterdayMonth = "2026-12",
            crossMonth = true,
        )
    }

    @Test
    fun englishLocaleUsesLocalizedMonthAndWeekdayInDayStrip() = SwingUtilities.invokeAndWait {
        val today = LocalDate(2027, 1, 2)
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val source = object : IclassfaceSource {
            override suspend fun fetchRecords(date: LocalDate): List<CheckinRecord> = emptyList()
        }
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val scene = ImageComposeScene(360, 740, Density(1f)) {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalNavigationEventDispatcherOwner provides owner,
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    IclassfaceScreen(source = source, onBack = {}, today = { today })
                }
            }
        }
        var time = 0L
        fun settle() = repeat(90) { time += 16_000_000L; scene.render(time) }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }.filter { it.boundsInRoot.height > 0f }
        fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        try {
            settle()
            val dayCells = nodes().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
            val cellTexts = dayCells.flatMap { it.texts() }
            assertTrue("Jan" in cellTexts, "Expected localized 'Jan' label in English DayStrip, got $cellTexts")
            assertFalse("1月" in cellTexts, "Hardcoded '1月' must not appear in English DayStrip: $cellTexts")
            val zhWeekdays = setOf("一", "二", "三", "四", "五", "六", "日")
            assertTrue(cellTexts.none { it in zhWeekdays }, "Chinese weekdays must not appear in English DayStrip: $cellTexts")
        } finally {
            scene.close()
            owner.viewModelStore.clear()
            AppLocale.overrideForTest(null)
        }
    }

    private fun verifyYesterdaySelection(
        today: LocalDate,
        expectedYesterday: LocalDate,
        expectedInitialMonth: String,
        expectedYesterdayMonth: String,
        crossMonth: Boolean,
    ) = SwingUtilities.invokeAndWait {
        val fetchedDates = mutableListOf<LocalDate>()
        val source = object : IclassfaceSource {
            override suspend fun fetchRecords(date: LocalDate): List<CheckinRecord> {
                fetchedDates += date
                return listOf(
                    CheckinRecord("测试同学", "0000000000", "$date 14:14:37", "中3-2306", "电子班牌刷卡"),
                    CheckinRecord("测试同学", "0000000000", "$date 08:05:11", "主B-102", "电子班牌人脸识别"),
                )
            }
        }
        val owner = object : LifecycleOwner, ViewModelStoreOwner, NavigationEventDispatcherOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
            override val viewModelStore = ViewModelStore()
            override val navigationEventDispatcher = NavigationEventDispatcher()
        }
        val scene = ImageComposeScene(360, 740, Density(1f)) {
            CompositionLocalProvider(
                LocalLifecycleOwner provides owner,
                LocalViewModelStoreOwner provides owner,
                LocalNavigationEventDispatcherOwner provides owner,
            ) {
                XJTUToolBoxTheme(darkModeOverride = "light") {
                    IclassfaceScreen(source = source, onBack = {}, today = { today })
                }
            }
        }
        var time = 0L
        fun settle() = repeat(90) { time += 16_000_000L; scene.render(time) }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }.filter { it.boundsInRoot.height > 0f }
        fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        fun SemanticsNode.descs() = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
        try {
            settle()
            val all = nodes()
            val calendarBtn = assertNotNull(
                all.firstOrNull { it.descs().any { d -> "选择更早的日期" in d } },
                "Calendar picker button must be present",
            )
            val dayCells = all.filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
            assertTrue(dayCells.isNotEmpty(), "DayStrip radio cells must be present")
            val btnRect = calendarBtn.boundsInRoot
            assertTrue(
                dayCells.none { cell ->
                    val r = cell.boundsInRoot
                    btnRect.left < r.right && btnRect.right > r.left && btnRect.top < r.bottom && btnRect.bottom > r.top
                },
                "Calendar button $btnRect must not overlap any DayStrip cell",
            )
            val labels = all.flatMap { it.texts() }
            assertTrue(expectedInitialMonth in labels, "Initial month $expectedInitialMonth missing in $labels")
            assertTrue("2 次" in labels, "StatusHero count tag missing in $labels")
            assertTrue("中3-2306" in labels && "主B-102" in labels, "StationLine locations missing in $labels")
            assertEquals(listOf(today), fetchedDates, "Initial fetch must request injected today")

            assertTrue(assertNotNull(calendarBtn.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
            settle()
            val dialogLabels = nodes().flatMap { it.texts() }
            assertTrue("选择日期" in dialogLabels && "确定" in dialogLabels, "Date picker dialog did not open: $dialogLabels")

            val yesterdaySpokenPrefix = "${expectedYesterday.month.number}月${expectedYesterday.day}日"
            if (crossMonth) {
                assertFalse(
                    nodes().any { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton && it.descs().any { d -> d.startsWith(yesterdaySpokenPrefix) } },
                    "Previous month day $yesterdaySpokenPrefix should not appear before navigating back",
                )
                val prevMonthBtn = assertNotNull(
                    nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.Button && it.descs().any { d -> "上个月" == d } },
                    "Previous month button must be present on first of month",
                )
                assertTrue(assertNotNull(prevMonthBtn.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
                settle()
            }

            assertEquals(today.minus(1, DateTimeUnit.DAY), expectedYesterday)
            val targetBtn = assertNotNull(
                nodes().firstOrNull {
                    it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton &&
                        it.descs().any { d -> d.startsWith(yesterdaySpokenPrefix) }
                },
                "Yesterday cell ($yesterdaySpokenPrefix) not found in calendar dialog",
            )
            assertTrue(assertNotNull(targetBtn.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
            settle()
            val confirmAction = assertNotNull(
                nodes().filter { node -> tree(node).any { "确定" in it.texts() } }
                    .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                    .lastOrNull(),
                "Confirm button action missing",
            )
            assertTrue(confirmAction.invoke())
            settle()
            assertEquals(listOf(today, expectedYesterday), fetchedDates, "Expected date change to fetch $expectedYesterday")
            val updatedLabels = nodes().flatMap { it.texts() }
            assertTrue(expectedYesterdayMonth in updatedLabels, "Updated month $expectedYesterdayMonth missing in $updatedLabels")
        } finally {
            scene.close()
            owner.viewModelStore.clear()
        }
    }
}
