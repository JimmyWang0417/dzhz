package com.xjtu.toolbox.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SessionGuardTest {
    @Test
    fun obsoleteOperationCannotContinueWhenNormalModeReturns() = runTest {
        var generation = 0L
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val old = async {
            val expected = generation
            assertFailsWith<StaleSessionOperation> {
                withSessionGuard({ generation == expected }) {
                    entered.complete(Unit)
                    resume.await()
                    withSessionGuard({ true }) { error("stale continuation reached") }
                }
            }
        }
        entered.await()
        generation += 2
        resume.complete(Unit)
        old.await()
        val expected = generation
        assertEquals("next round", withSessionGuard({ generation == expected }) { "next round" })
    }
}
