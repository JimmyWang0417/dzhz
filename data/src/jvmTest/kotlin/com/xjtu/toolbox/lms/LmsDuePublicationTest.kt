package com.xjtu.toolbox.lms

import kotlinx.coroutines.*
import kotlin.test.*

class LmsDuePublicationTest {
    private val account = "testDeadlinePublication"
    private val todo = LmsTodo("homework", 1, 2, "Course", "Synthetic", null)

    @AfterTest fun cleanup() = LmsDeadlineCache.clear(account)

    @Test fun switchWhileWaitingForPublishDiscardsOldAccountResult() = runBlocking {
        var current = true
        val result = collectLmsDeadlines(account, { listOf(todo) }, { write ->
            current = false
            write()
        }) { current }
        assertTrue(result.isEmpty())
        assertTrue(LmsDeadlineCache.load(account).isEmpty())
    }

    @Test fun cancelledCallerCannotPublishAfterFetch() = runBlocking {
        val job = launch {
            collectLmsDeadlines(account, { listOf(todo) }, { write ->
                cancel()
                write()
            }) { true }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertTrue(LmsDeadlineCache.load(account).isEmpty())
    }
}
