package com.xjtu.toolbox.card

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.dev.DemoOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CampusCardRefreshTest {
    @Test
    fun resumeAndPaymentUseSeparateIntervalsAndDoNotThrottleAnotherAccount() = runTest {
        val first = CardForegroundRefresh()
        val requests = mutableListOf<Boolean>()
        suspend fun resume(at: Long) = first.tryRefresh(at) { requests.add(it) }
        resume(100_000L)
        resume(102_000L)
        first.paymentOpened()
        resume(108_000L)
        resume(110_000L)
        resume(167_999L)
        resume(168_000L)
        assertEquals(listOf(false, true, false), requests)

        val other = CardForegroundRefresh()
        other.tryRefresh(168_001L) { requests.add(it) }
        assertEquals(listOf(false, true, false, false), requests)
    }

    @Test
    fun cancelledRefreshCanRetryOnResumeButOrdinaryFailureStillThrottles() = runTest {
        val gate = CardForegroundRefresh()
        val started = CompletableDeferred<Unit>()
        val paused = launch {
            gate.tryRefresh(100_000L) {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        paused.cancelAndJoin()

        val failed = runCatching { gate.tryRefresh(101_000L) { throw java.io.IOException() } }
        assertTrue(failed.exceptionOrNull() is java.io.IOException)
        val attempts = mutableListOf<Long>()
        for (at in listOf(102_000L, 160_999L, 161_000L)) {
            gate.tryRefresh(at) { attempts.add(at) }
        }
        assertEquals(listOf(161_000L), attempts)
    }

    @Test
    fun cancelledPaymentRefreshKeepsPendingPaymentWithoutAnotherDelay() = runTest {
        val gate = CardForegroundRefresh()
        gate.tryRefresh(100_000L) {}
        gate.paymentOpened()
        val cancelled = runCatching { gate.tryRefresh(106_000L) { throw CancellationException() } }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
        assertTrue(gate.paymentPending)
        gate.tryRefresh(107_000L) { assertTrue(it) }
        assertEquals(false, gate.paymentPending)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test
    fun fastPaymentDoesNotDropPendingRefresh() = runTest {
        val gate = CardForegroundRefresh()
        val requests = mutableListOf<Boolean>()
        gate.tryRefresh(100_000L) { requests.add(it) }
        gate.paymentOpened()
        gate.tryRefresh(102_000L) { requests.add(it) }
        assertEquals(listOf(false, true), requests)
        assertEquals(3_000L, testScheduler.currentTime)
        assertEquals(false, gate.paymentPending)
    }

    @Test
    fun sameAccountReactivatedDuringPaymentDelayCannotUseOldSite() = runTest {
        val previousEpoch = AccountContext.switchEpoch
        try {
            val gate = CardForegroundRefresh()
            gate.tryRefresh(100_000L) {}
            gate.paymentOpened()
            val current = DemoOptions.captureNormalSession()
            launch {
                delay(1_000L)
                AccountContext.advanceSwitchEpoch()
            }
            val failure = runCatching {
                gate.tryRefresh(102_000L) {
                    withSessionGuard(current) { error("Old site should never be used") }
                }
            }.exceptionOrNull()
            assertTrue(failure is StaleSessionOperation)
        } finally {
            AccountContext.switchEpoch = previousEpoch
        }
    }

    @Test
    fun recentPageWriteSuppressesAutomaticDuplicateButClockRollbackDoesNotBlock() {
        assertNull(cardRefreshDelay(120_000L, 118_000L, afterPayment = false))
        assertEquals(3_000L, cardRefreshDelay(120_000L, 118_000L, afterPayment = true))
        assertEquals(0L, cardRefreshDelay(120_000L, 110_000L, afterPayment = true))
        assertEquals(0L, cardRefreshDelay(120_000L, 121_000L, afterPayment = false))
        assertEquals(0L, cardRefreshDelay(120_000L, 0L, afterPayment = false))
    }

    @Test
    fun partialFailurePreservesBalanceAndDistinguishesFailureFromZeroSpending() = runTest {
        val info = CardInfo(balance = 42.5)
        val (updated, unavailable) = fetchCardUpdate({ info }) { throw java.io.IOException() }
        assertEquals(info, updated)
        assertNull(unavailable)
        val (_, empty) = fetchCardUpdate({ info }) { emptyList() }
        assertEquals(emptyList<Transaction>(), empty)
    }

    @Test
    fun cancelledRequestDoesNotPublishPartialBalance() = runTest {
        val failure = runCatching {
            fetchCardUpdate({ CardInfo(balance = 42.5) }) { throw CancellationException() }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
    }

    @Test
    fun independentlyUpdatedBalanceTakesPriorityOverOldMonthlySnapshot() {
        val snapshot = CampusCardSnapshot(cardInfo = CardInfo(balance = 82.5))
        assertEquals(0.0, requireNotNull(cardBalance(0f, snapshot)), 0.0)
        assertEquals(19.5, requireNotNull(cardBalance(19.5f, null)), 0.0)
        assertEquals(82.5, requireNotNull(cardBalance(Float.NaN, snapshot)), 0.0)
        assertNull(cardBalance(null, null))
    }
}
