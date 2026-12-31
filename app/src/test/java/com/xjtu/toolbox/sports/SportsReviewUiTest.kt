package com.xjtu.toolbox.sports

import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.DzhzTheme
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.*
import com.xjtu.toolbox.testing.ComposeTestApplication
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class, qualifiers = "w360dp-h800dp")
@LooperMode(LooperMode.Mode.PAUSED)
class SportsReviewUiTest {
    @get:Rule val compose = createComposeRule()
    private val recent = FitnessYear("2025", "2025 学年", true)
    private val older = FitnessYear("2024", "2024 学年", false)
    private fun score(year: String) = FitnessScore("", "", "80", "良好", "", "", "", "",
        listOf(FitnessItem("肺活量", "$year 成绩", "良好", "green")))

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun damagedJournalRecoveryRequiresSchoolReviewAndExplicitRiskAcceptance() {
        val source = CampusSportsViewModelTest.FakeSource()
        val journal = SportsWriteJournal().apply { write("synthetic damaged journal") }
        val vm = CampusSportsViewModel(source, SportsWriteStore(journal))
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(io.github.dzhz.ui.motion.LocalReducedEffects provides true) {
                    SportsPageScaffold(vm, vm.destination, {})
                }
            }
        }
        compose.onNodeWithText("恢复日志").performScrollTo().performClick()
        compose.onNodeWithText("解除本机限制").assertIsNotEnabled()
        compose.onAllNodes(isToggleable())[0].performScrollTo().performClick()
        compose.onNodeWithText("解除本机限制").assertIsNotEnabled()
        compose.onAllNodes(isToggleable())[1].performScrollTo().performClick()
        compose.onNodeWithText("解除本机限制").assertIsEnabled().performScrollTo().performClick()
        compose.runOnIdle {
            org.junit.Assert.assertFalse(vm.writeUncertain)
            org.junit.Assert.assertNull(SportsWriteStore(journal).read())
            assertEquals(0, source.writes)
        }
    }

    @Test fun switchingAccountsDiscardsTheOldRecoveryDialogAndConsent() {
        val firstStore = SportsWriteStore(SportsWriteJournal().apply { write("same corrupt bytes") })
        val secondStore = SportsWriteStore(SportsWriteJournal().apply { write("same corrupt bytes") })
        val first = CampusSportsViewModel(CampusSportsViewModelTest.FakeSource(), firstStore)
        val second = CampusSportsViewModel(CampusSportsViewModelTest.FakeSource(), secondStore)
        var current by mutableStateOf(first)
        compose.setContent {
            DzhzTheme {
                CompositionLocalProvider(io.github.dzhz.ui.motion.LocalReducedEffects provides true) {
                    SportsPageScaffold(current, current.destination, {})
                }
            }
        }
        compose.onNodeWithText("恢复日志").performClick()
        compose.onAllNodes(isToggleable())[0].performScrollTo().performClick()
        compose.runOnIdle { current = second }
        compose.onNodeWithText("解除本机办理限制？").assertDoesNotExist()
        compose.onNodeWithText("恢复日志").performClick()
        compose.onAllNodes(isToggleable())[0].assertIsOff()
        compose.onAllNodes(isToggleable())[1].assertIsOff()
        compose.onNodeWithText("解除本机限制").assertIsNotEnabled()
        compose.runOnIdle {
            org.junit.Assert.assertNotNull(firstStore.read())
            org.junit.Assert.assertNotNull(secondStore.read())
        }
    }

    @Test fun returningFromAnItemRestoresTheSelectedAcademicYear() {
        val source = object : FitnessSource {
            override suspend fun years() = listOf(recent, older)
            override suspend fun score(yearNum: String) = this@SportsReviewUiTest.score(yearNum)
        }
        var detail by mutableStateOf(false)
        compose.setContent {
            DzhzTheme {
                val saved = rememberSaveableStateHolder()
                if (detail) TextLink("返回成绩", { detail = false })
                else saved.SaveableStateProvider("fitness") {
                    FitnessScreen(source, {}, onItemClick = { year, _ ->
                        assertEquals(older, year)
                        detail = true
                    })
                }
            }
        }
        compose.onNodeWithText("2025 成绩").assertExists()
        compose.onNodeWithContentDescription("切换学年").performClick()
        compose.onNodeWithText(older.name).performClick()
        compose.onNodeWithText("2024 成绩").assertExists()
        compose.onNodeWithText("肺活量").performClick()
        compose.onNodeWithText("返回成绩").performClick()
        compose.onNodeWithText("2024 成绩").assertExists()
        compose.onNodeWithText("2025 成绩").assertDoesNotExist()
    }

    @Test fun oldItemsCannotOpenNewYearDetailsWhileTheNewScoreIsLoading() {
        val wait = CompletableDeferred<Unit>()
        val source = object : FitnessSource {
            override suspend fun years() = listOf(recent, older)
            override suspend fun score(yearNum: String): FitnessScore {
                if (yearNum == older.yearNum) wait.await()
                return this@SportsReviewUiTest.score(yearNum)
            }
        }
        var opened = 0
        compose.setContent { DzhzTheme { FitnessScreen(source, {}, onItemClick = { _, _ -> opened++ }) } }
        compose.onNodeWithText("2025 成绩").assertExists()
        compose.onNodeWithContentDescription("切换学年").performClick()
        compose.onNodeWithText(older.name).performClick()
        compose.onNodeWithText("肺活量").performClick()
        compose.runOnIdle { assertEquals(0, opened); wait.complete(Unit) }
        compose.onNodeWithText("2024 成绩").assertExists()
        compose.onNodeWithText("肺活量").performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    /** 登录失效时页面留在原处：新学年没取到，不能还显示上一学年的成绩。 */
    @Test fun expiredYearChangeDoesNotKeepThePreviousYearsScore() {
        class Expired : RuntimeException("登录态已失效"), SessionExpiredFailure
        val source = object : FitnessSource {
            override suspend fun years() = listOf(recent, older)
            override suspend fun score(yearNum: String): FitnessScore =
                if (yearNum == older.yearNum) throw Expired() else this@SportsReviewUiTest.score(yearNum)
        }
        var expired = 0
        compose.setContent {
            CompositionLocalProvider(LocalAuthExpiry provides AuthExpiryHandler { _, _ -> expired++ }) {
                DzhzTheme { FitnessScreen(source, {}) }
            }
        }
        compose.onNodeWithText("2025 成绩").assertExists()
        compose.onNodeWithContentDescription("切换学年").performClick()
        compose.onNodeWithText(older.name).performClick()
        compose.onNodeWithText("2025 成绩").assertDoesNotExist()
        compose.runOnIdle { assertEquals(1, expired) }
    }
}
