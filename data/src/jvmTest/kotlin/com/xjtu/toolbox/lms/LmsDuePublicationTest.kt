package com.xjtu.toolbox.lms

import kotlinx.coroutines.*
import kotlin.test.*

class LmsDuePublicationTest {
    private val account = "testDeadlinePublication"
    private val todo = LmsTodo("homework", 1, 2, "Course", "Synthetic", null)

    @AfterTest fun cleanup() = LmsDueStore.clear(account)

    @Test fun switchWhileWaitingForPublishDiscardsOldAccountResult() = runBlocking {
        var current = true
        val result = LmsDueCollector.collect({ listOf(todo) }, account, { write ->
            current = false
            write()
        }) { current }
        assertTrue(result.isEmpty())
        assertTrue(LmsDueStore.load(account).isEmpty())
    }

    @Test fun cancelledCallerCannotPublishAfterFetch() = runBlocking {
        val job = launch {
            LmsDueCollector.collect({ listOf(todo) }, account, { write ->
                cancel()
                write()
            }) { true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(LmsDueStore.load(account).isEmpty())
    }
}
