package com.xjtu.toolbox.attendance

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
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
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class)
class AttendanceStatsLayoutTest {

    @Test
    fun overviewStatsShowLeaveCountWithoutOverlapAt360dpInChinese() {
        verifyOverviewStats(
            language = ResolvedLanguage.ZH_CN,
            statsTabLabel = "统计",
            expectedLabels = listOf("出勤率", "正常", "迟到", "缺勤", "请假 2"),
            expectedRate = "90%",
        )
    }

    @Test
    fun overviewStatsShowLeaveCountWithoutOverlapAt360dpInEnglish() {
        verifyOverviewStats(
            language = ResolvedLanguage.EN,
            statsTabLabel = "Stats",
            expectedLabels = listOf("Rate", "Normal", "Late", "Absent", "Leave 2"),
            expectedRate = "90%",
        )
    }

    @Test
    fun unclassifiedResultsShowDashInsteadOfHundredPercent() {
        val mixed = CourseAttendanceStat(
            subjectName = "示例课程",
            subjectCode = "TEST1001",
            normalCount = 1,
            lateCount = 0,
            absenceCount = 0,
            leaveEarlyCount = 0,
            leaveCount = 0,
            total = 2,
        )
        assertTrue(mixed.hasUnclassifiedResults())
        assertEquals("—", formatAttendanceRate(mixed.normalCount, mixed.leaveCount, mixed.knownResultCount(), mixed.hasUnclassifiedResults()))
        verifyOverviewStats(
            language = ResolvedLanguage.ZH_CN,
            statsTabLabel = "统计",
            expectedLabels = listOf("出勤率", "正常", "迟到", "缺勤", "请假 0"),
            expectedRate = "—",
            stats = listOf(mixed),
            forbiddenTexts = listOf("100%"),
        )
    }

    @Test
    fun missingServerTotalZeroStillComputesRate() {
        val missingTotal = CourseAttendanceStat(
            subjectName = "示例课程",
            subjectCode = "TEST1001",
            normalCount = 7,
            lateCount = 1,
            absenceCount = 0,
            leaveEarlyCount = 0,
            leaveCount = 2,
            total = 0,
        )
        assertFalse(missingTotal.hasUnclassifiedResults())
        assertEquals("90%", formatAttendanceRate(missingTotal.normalCount, missingTotal.leaveCount, missingTotal.knownResultCount(), missingTotal.hasUnclassifiedResults()))
        verifyOverviewStats(
            language = ResolvedLanguage.ZH_CN,
            statsTabLabel = "统计",
            expectedLabels = listOf("出勤率", "正常", "迟到", "缺勤", "请假 2"),
            expectedRate = "90%",
            stats = listOf(missingTotal),
        )
    }

    @Test
    fun serverTotalIncludingLeaveEarlyDoesNotMarkUnclassified() {
        val withLeaveEarly = CourseAttendanceStat(
            subjectName = "示例课程",
            subjectCode = "TEST1001",
            normalCount = 7,
            lateCount = 1,
            absenceCount = 0,
            leaveEarlyCount = 1,
            leaveCount = 1,
            total = 10,
        )
        assertFalse(withLeaveEarly.hasUnclassifiedResults())
        assertTrue(withLeaveEarly.copy(total = 11).hasUnclassifiedResults())
    }

    @Test
    fun overviewRateShowsDashWhenAnyCourseHasUnclassifiedResults() {
        val clean = CourseAttendanceStat("课程甲", "TEST1001", normalCount = 1, lateCount = 0, absenceCount = 0, leaveEarlyCount = 0, leaveCount = 0, total = 0)
        val mixed = CourseAttendanceStat("课程乙", "TEST1002", normalCount = 1, lateCount = 0, absenceCount = 0, leaveEarlyCount = 0, leaveCount = 0, total = 2)
        verifyOverviewStats(
            language = ResolvedLanguage.ZH_CN,
            statsTabLabel = "统计",
            expectedLabels = listOf("出勤率", "正常", "迟到", "缺勤", "请假 0"),
            expectedRate = "—",
            stats = listOf(clean, mixed),
            firstCourseTitle = "课程甲",
        )
    }

    private fun verifyOverviewStats(
        language: ResolvedLanguage,
        statsTabLabel: String,
        expectedLabels: List<String>,
        expectedRate: String,
        stats: List<CourseAttendanceStat> = listOf(
            CourseAttendanceStat(
                subjectName = "示例课程",
                subjectCode = "TEST1001",
                normalCount = 7,
                lateCount = 1,
                absenceCount = 0,
                leaveEarlyCount = 0,
                leaveCount = 2,
                total = 10,
            ),
        ),
        firstCourseTitle: String = "示例课程",
        forbiddenTexts: List<String> = emptyList(),
    ) = SwingUtilities.invokeAndWait {
        AppLocale.overrideForTest(language)
        val source = object : AttendanceSource by AttendanceViewModelTest.FakeAttendanceSource() {
            override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> = stats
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
                    AttendanceScreen(source = source, onBack = {})
                }
            }
        }
        var time = 0L
        fun settle() = repeat(90) { time += 16_000_000L; scene.render(time) }
        fun tree(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::tree)
        fun nodes() = scene.semanticsOwners.flatMap { tree(it.rootSemanticsNode) }.filter { it.boundsInRoot.height > 0f }
        fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { L10nTbdMarkers.strip(it.text).replace("\u2060?", "") }
        try {
            settle()
            val statsTabAction = assertNotNull(
                nodes().filter { node -> tree(node).any { statsTabLabel in it.texts() } }
                    .mapNotNull { it.config.getOrNull(SemanticsActions.OnClick)?.action }
                    .lastOrNull(),
                "Stats tab '$statsTabLabel' not found",
            )
            assertTrue(statsTabAction.invoke())
            settle()

            val all = nodes()
            val allTexts = all.flatMap { it.texts() }
            for (forbidden in forbiddenTexts) {
                assertFalse(forbidden in allTexts, "Did not expect '$forbidden' in $allTexts")
            }

            val courseNode = assertNotNull(
                all.firstOrNull { firstCourseTitle in it.texts() },
                "Expected course card title '$firstCourseTitle' in $allTexts",
            )
            val overviewRateNode = assertNotNull(
                all.filter { expectedRate in it.texts() && it.boundsInRoot.bottom <= courseNode.boundsInRoot.top }
                    .minByOrNull { it.boundsInRoot.top },
                "Expected overview rate '$expectedRate' above course card (${courseNode.boundsInRoot}) in $allTexts",
            )
            val rateBounds = overviewRateNode.boundsInRoot
            assertTrue(rateBounds.left >= 0f && rateBounds.right <= 360f, "Overview rate '$expectedRate' out of 360dp bounds: $rateBounds")
            assertTrue(rateBounds.width > 0f && rateBounds.height > 0f, "Overview rate '$expectedRate' has empty bounds: $rateBounds")
            assertTrue(
                rateBounds.bottom <= courseNode.boundsInRoot.top,
                "Overview rate '$expectedRate' ($rateBounds) must appear inside overview card above course card (${courseNode.boundsInRoot})",
            )
            val labelNodes = expectedLabels.map { label ->
                label to assertNotNull(
                    all.filter { label in it.texts() }.minByOrNull { it.boundsInRoot.top },
                    "Expected label '$label' in $allTexts",
                )
            }
            for ((label, node) in labelNodes) {
                val b = node.boundsInRoot
                assertTrue(b.left >= 0f && b.right <= 360f, "Label '$label' out of 360dp bounds: $b")
                assertTrue(b.width > 0f && b.height > 0f, "Label '$label' has empty bounds: $b")
                assertTrue(
                    b.bottom <= courseNode.boundsInRoot.top,
                    "Overview label '$label' ($b) must appear inside overview card above course card (${courseNode.boundsInRoot})",
                )
            }
            for (i in labelNodes.indices) {
                for (j in i + 1 until labelNodes.size) {
                    val (l1, n1) = labelNodes[i]
                    val (l2, n2) = labelNodes[j]
                    val a = n1.boundsInRoot
                    val b = n2.boundsInRoot
                    val overlaps = a.left < b.right && a.right > b.left && a.top < b.bottom && a.bottom > b.top
                    assertTrue(!overlaps, "Labels '$l1' ($a) and '$l2' ($b) must not overlap")
                }
            }
        } finally {
            scene.close()
            owner.viewModelStore.clear()
            AppLocale.overrideForTest(null)
        }
    }
}
