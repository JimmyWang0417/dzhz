package com.xjtu.toolbox.lms

import kotlinx.coroutines.*
import kotlin.test.*

class LmsDuePublicationTest {
    private val account = "testDeadlinePublication"
    private val todo = LmsTodo("homework", 1, 2, "Course", "Synthetic", null)

    @AfterTest fun cleanup() {
        LmsDeadlineCache.clear(account)
        com.xjtu.toolbox.inbox.InboxStore.clearAccount(account)
    }

    @Test fun submissionOnlyCompletesTheMatchingHomework() {
        val homework = LmsDue(courseId = 2, activityId = 1, fetchedAt = 42)
        val quiz = homework.copy(exam = true)
        val other = homework.copy(courseId = 3)
        LmsDeadlineCache.save(listOf(homework, quiz, other), account)
        confirmLmsHomework(account, 2, 1)
        val saved = LmsDeadlineCache.load(account)
        assertTrue(saved.single { it.courseId == 2 && !it.exam }.submitted)
        assertTrue(quiz in saved)
        assertTrue(other in saved)
    }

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
