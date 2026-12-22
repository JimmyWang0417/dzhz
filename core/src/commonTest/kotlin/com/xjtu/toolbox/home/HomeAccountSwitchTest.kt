package com.xjtu.toolbox.home

import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.*

class HomeAccountSwitchTest {
    private class Switched : Exception(), AccountSwitchedFailure

    @Test fun expiredFitnessSessionDoesNotTryAnOlderYearOrReturnAnEmptyStat() = runTest {
        class Expired : Exception(), com.xjtu.toolbox.error.SessionExpiredFailure
        var calls = 0
        val source = object : FitnessSource {
            override suspend fun years() = listOf(FitnessYear("2021", "2021", true), FitnessYear("2020", "2020", false))
            override suspend fun score(yearNum: String): FitnessScore {
                calls++
                throw Expired()
            }
        }
        assertFailsWith<Expired> { homeStatOrEmpty { loadFitnessHome(source) } }
        assertEquals(1, calls)
    }

    @Test fun switchedFitnessSourceDoesNotContinueWithOlderYears() = runTest {
        var calls = 0
        val source = object : FitnessSource {
            override suspend fun years() = listOf(FitnessYear("2021", "2021", true), FitnessYear("2020", "2020", false))
            override suspend fun score(yearNum: String): FitnessScore {
                calls++
                throw Switched()
            }
        }
        assertFailsWith<Switched> { loadFitnessHome(source) }
        assertEquals(1, calls)
    }

    @Test fun switchedTransactionsNeverWriteBalanceEvenBeforeOwnerFlagChanges() = runTest {
        var writes = 0
        val source = object : CampusCardSource by DemoScheduleHost().student.campusCard {
            override suspend fun card() = CardInfo(balance = 40.0)
            override suspend fun transactions(from: LocalDate, to: LocalDate, page: Int, pageSize: Int): Pair<Int, List<Transaction>> =
                throw Switched()
            override suspend fun persistCard(card: CardInfo, accountId: String?) { writes++ }
        }
        assertFailsWith<Switched> { refreshHomeCampusCard(source, "fixture", { true }) }
        assertEquals(0, writes)
    }

    @Test fun switchDuringPersistenceDoesNotReturnOldAccountStat() = runTest {
        var current = true
        val source = object : CampusCardSource by DemoScheduleHost().student.campusCard {
            override suspend fun card() = CardInfo(balance = 40.0)
            override suspend fun transactions(from: LocalDate, to: LocalDate, page: Int, pageSize: Int) =
                0 to emptyList<Transaction>()
            override suspend fun persist(card: CardInfo, transactions: List<Transaction>, from: LocalDate, to: LocalDate, accountId: String?) {
                current = false
            }
        }
        assertNull(refreshHomeCampusCard(source, "fixture", { current }))
        assertFalse(current)
    }

    @Test fun switchedFeedStopsRoundWithoutRecordingAServiceFailure() = runTest {
        var switched = true
        val calls = mutableListOf<String>()
        val feeds = listOf(
            HomeFeed(AppRoute.CampusBus, 60_000L) {
                calls += "bus"
                if (switched) throw Switched()
                HomeStat("ok")
            },
            HomeFeed(AppRoute.YellowPage, 60_000L) { calls += "directory"; HomeStat("ok") },
        )
        val round = PublicHomeRound(feeds, { true }, { true }, { 1000L })
        round.refresh(false)
        assertEquals(listOf("bus"), calls)
        switched = false
        round.refresh(false)
        assertEquals(listOf("bus", "bus", "directory"), calls)
    }
}
