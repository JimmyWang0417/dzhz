package com.xjtu.toolbox.profile

import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

class StudentInfoStateTest {
    @Test
    fun initialFetchIsSilentAndCachedProfileSurvivesUntilInteractiveRetry() = runTest {
        val cached = StudentInfoDoc(emptyList())
        val fresh = StudentInfoDoc(listOf(StudentInfoPart("base", emptyList(), restricted = false)))
        val requests = mutableListOf<Boolean>()
        val saved = mutableListOf<StudentInfoDoc>()
        val state = StudentInfoState(
            scope = this,
            fetch = { interactive ->
                requests += interactive
                if (!interactive) error("verification required")
                fresh
            },
            save = { saved += it },
            io = StandardTestDispatcher(testScheduler),
            classifyError = { StudentInfoError.VERIFICATION_REQUIRED },
            cached = cached,
        )

        state.load()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(false), requests)
        assertSame(cached, state.doc)
        assertNotNull(state.error)
        assertEquals(0, state.revealToken)

        state.load(interactive = true)
        testScheduler.advanceUntilIdle()
        assertSame(fresh, state.doc)
        assertNull(state.error)
        assertEquals(0, state.revealToken)

        state.reveal()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf(false, true, true), requests)
        assertEquals(1, state.revealToken)
        assertEquals(listOf(fresh), saved)
    }
}
