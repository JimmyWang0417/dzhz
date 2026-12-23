package com.xjtu.toolbox.feedback

import androidx.compose.runtime.saveable.SaverScope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AskSubmissionTest {
    private val store = FeedbackStore("test_submission_diagnostics").apply { draft = "" }

    private fun restore(state: AskSubmission): AskSubmission {
        val saver = AskSubmission.saver(store)
        val saved = with(saver) { checkNotNull(SaverScope { true }.save(state)) }
        assertFalse("secret" in saved.toString())
        return checkNotNull(saver.restore(saved))
    }

    @Test fun cancellingAfterPreviewSurvivesFormAndPageRecreation() {
        val state = AskSubmission(store)
        var reads = 0
        val read = { "secret ${++reads}" }
        assertEquals("secret 1", state.details(read))
        assertEquals("secret 1", state.details(read))
        state.chooseDiagnostics(false)
        assertNull(state.details(read))
        val restored = restore(state)
        assertFalse(restored.attachDiagnostics)
        assertNull(restored.details(read))
        assertEquals(1, reads)
        restored.chooseDiagnostics(true)
        assertEquals("secret 2", restored.details(read))
    }

    @Test fun restoringAnEnabledPreviewRequiresOptingInAgain() {
        val state = AskSubmission(store)
        var reads = 0
        val read = { "secret ${++reads}" }
        assertEquals("secret 1", state.details(read))
        store.draft = "unfinished"
        val restored = restore(state)
        assertEquals("unfinished", restored.content)
        assertFalse(restored.attachDiagnostics)
        assertNull(restored.details(read))
        assertEquals(1, reads)
        restored.chooseDiagnostics(true)
        assertEquals("secret 2", restored.details(read))
    }

    @Test fun categoryChangesDiscardSnapshotAndDiskDraftDoesNotImplyConsent() {
        val state = AskSubmission(store)
        assertEquals("secret", state.details { "secret" })
        state.chooseCategory("新点子")
        val restored = restore(state)
        assertEquals("新点子", restored.category)
        assertNull(restored.details { "obsolete" })
        restored.chooseCategory("有bug")
        assertTrue(restored.attachDiagnostics)
        assertNull(restored.details { "" })
        store.draft = "unfinished"
        assertFalse(AskSubmission(store).attachDiagnostics)
    }
}
