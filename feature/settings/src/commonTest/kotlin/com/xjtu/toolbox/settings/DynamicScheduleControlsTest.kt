package com.xjtu.toolbox.settings

import kotlin.test.*

class DynamicScheduleControlsTest {
    private val saved = mutableListOf<Boolean>()
    private val hints = mutableListOf<Boolean>()
    private val messages = mutableListOf<String>()
    private val answers = mutableListOf<(Boolean?) -> Unit>()
    private val controls = DynamicScheduleControls(false, true, saved::add, hints::add, messages::add)

    @Test fun grantIsConsumedOnceAndTurningOffInvalidatesPreviousRequest() {
        repeat(2) { controls.changeEnabled(true, false, answers::add) }
        assertEquals(1, answers.size)
        assertFalse(controls.enabled)
        controls.changeEnabled(false, false) { fail() }
        controls.changeEnabled(true, false, answers::add)
        answers.first()(true)
        assertFalse(controls.enabled)
        answers.last()(true)
        answers.last()(false)
        assertTrue(controls.enabled)
        assertEquals(listOf(false, true), saved)
        assertTrue(messages.isEmpty())
    }

    @Test fun cancelAndDeniedDoNotChangePreferenceAndCanRetry() {
        controls.changeEnabled(true, false) { it(null) }
        assertTrue(messages.isEmpty())
        controls.changeEnabled(true, false) { it(false) }
        assertEquals(1, messages.size)
        assertTrue(saved.isEmpty())
        controls.changeEnabled(true, true) { fail() }
        controls.changeWalkHint(false)
        assertEquals(listOf(true), saved)
        assertEquals(listOf(false), hints)
        assertFalse(controls.walkHint)
    }

    @Test fun restoredLauncherConsumesOneResultWithoutRequestingAgain() {
        controls.changeEnabled(true, false, answers::add)
        val restored = DynamicScheduleControls(false, true, saved::add, hints::add, messages::add)
        if (controls.waitingForPermission) restored.restorePermissionRequest()
        restored.changeEnabled(true, false) { fail("duplicate prompt") }
        restored.finishPermission(true)
        restored.finishPermission(false)
        assertTrue(restored.enabled)
        assertFalse(restored.waitingForPermission)
        assertEquals(listOf(true), saved)
        assertTrue(messages.isEmpty())
    }

    @Test fun cancelledOrRevokedRestoredRequestDoesNotCommit() {
        controls.restorePermissionRequest()
        controls.finishPermission(null)
        assertFalse(controls.waitingForPermission)
        controls.changeEnabled(true, false, answers::add)
        controls.changeEnabled(false, false) { fail() }
        controls.finishPermission(true)
        assertEquals(listOf(false), saved)
        assertTrue(messages.isEmpty())
    }

    @Test fun failuresKeepPreviousStateAndReleaseRequest() {
        var writable = false
        val state = DynamicScheduleControls(false, true,
            { check(writable); saved.add(it) }, { check(writable); hints.add(it) }, messages::add)
        state.changeEnabled(true, false) { error("launch") }
        assertFalse(state.waitingForPermission)
        state.changeEnabled(true, false) { it(true) }
        state.changeWalkHint(false)
        assertFalse(state.enabled)
        assertTrue(state.walkHint)
        assertEquals(3, messages.size)
        writable = true
        state.changeEnabled(true, false) { it(true) }
        state.changeWalkHint(false)
        assertTrue(state.enabled)
        assertFalse(state.walkHint)
    }

    @Test fun coroutineCancellationReleasesPromptAndPropagates() {
        assertFailsWith<kotlinx.coroutines.CancellationException> {
            controls.changeEnabled(true, false) { throw kotlinx.coroutines.CancellationException() }
        }
        assertFalse(controls.waitingForPermission)
        assertTrue(messages.isEmpty())
        controls.changeEnabled(true, false) { it(true) }
        assertTrue(controls.enabled)
    }
}
