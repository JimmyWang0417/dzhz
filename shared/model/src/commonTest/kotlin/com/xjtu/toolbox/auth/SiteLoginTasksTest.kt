package com.xjtu.toolbox.auth

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class SiteLoginTasksTest {
    @Test fun recentValidationExpiresAtFiveMinutes() {
        kotlin.test.assertFalse(isRecentSiteValidation(-1))
        kotlin.test.assertTrue(isRecentSiteValidation(0))
        kotlin.test.assertTrue(isRecentSiteValidation(299_999))
        kotlin.test.assertFalse(isRecentSiteValidation(300_000))
    }

    @Test fun sameAccountAndSiteJoinUntilCompleted() = runTest {
        val tasks = SiteLoginTasks<String>(this)
        val finish = CompletableDeferred<Unit>()
        var count = 0
        fun start(id: String, type: LoginType) = tasks.start(type, { id }, { 7L }, { MutableStateFlow(false) }, { it }) { who, generation ->
            count++
            finish.await()
            assertEquals(7L, generation)
            who
        }
        val one = start("A", LoginType.JWXT)
        assertSame(one, start("A", LoginType.JWXT))
        val two = start("B", LoginType.JWXT)
        val card = start("A", LoginType.CAMPUS_CARD)
        finish.complete(Unit)
        assertEquals(listOf("A","B","A"), awaitAll(one, two, card))
        assertEquals(3, count)
        assertNotSame(one, start("A", LoginType.JWXT))
    }

    @Test fun leavingPageOnlyCancelsWaiterAndSwitchCancelsTask() = runTest {
        val tasks = SiteLoginTasks<String>(this)
        val began = CompletableDeferred<Unit>()
        val task = tasks.start(LoginType.JWXT, { "A" }, { 0L }, { MutableStateFlow(false) }, { it }) { _, _ ->
            began.complete(Unit)
            awaitCancellation()
        }
        val waiter = launch { task.await() }
        began.await()
        waiter.cancelAndJoin()
        assertTrue(task.isActive)
        tasks.clear()
        task.join()
        assertTrue(task.isCancelled)
    }
}
