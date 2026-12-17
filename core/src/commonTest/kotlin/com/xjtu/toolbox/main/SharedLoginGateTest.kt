package com.xjtu.toolbox.main

import com.xjtu.toolbox.auth.SiteLoginGateResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class SharedLoginGateTest {
    @Test
    fun quickFailurePreservesCooldown() = runTest {
        val failure = SiteLoginGateResult("网关冷却", retryAfterSeconds = 23L)
        val initialWait = mutableListOf<Boolean>()

        val result = awaitSiteLoginGateResult(MutableStateFlow(false), { failure }, testTimeSource) {
            initialWait += it
        }

        assertEquals(listOf(false), initialWait)
        assertEquals(0L, testScheduler.currentTime)
        assertSame(failure, result)
        assertEquals(23L, result.retryAfterSeconds)
        assertFalse(result.ok)
    }

    @Test
    fun timeoutKeepsWaitingForTheOriginalTask() = runTest {
        val success = SiteLoginGateResult(null)
        val task = async {
            delay(16_000L)
            success
        }
        val initialWait = mutableListOf<Pair<Boolean, Long>>()

        val result = awaitSiteLoginGateResult(MutableStateFlow(false), { task.await() }, testTimeSource) {
            initialWait += it to testScheduler.currentTime
        }

        assertEquals(listOf(true to 15_000L), initialWait)
        assertEquals(16_000L, testScheduler.currentTime)
        assertSame(success, result)
    }

    @Test
    fun mfaPausesThePageTimeout() = runTest {
        val paused = MutableStateFlow(false)
        launch {
            delay(5_000L)
            paused.value = true
            delay(20_000L)
            paused.value = false
        }
        val failure = SiteLoginGateResult("站点登录失败")
        val task = async {
            delay(36_000L)
            failure
        }
        val initialWait = mutableListOf<Pair<Boolean, Long>>()

        val result = awaitSiteLoginGateResult(paused, { task.await() }, testTimeSource) {
            initialWait += it to testScheduler.currentTime
        }

        assertEquals(listOf(true to 35_000L), initialWait)
        assertEquals(36_000L, testScheduler.currentTime)
        assertSame(failure, result)
    }
}
