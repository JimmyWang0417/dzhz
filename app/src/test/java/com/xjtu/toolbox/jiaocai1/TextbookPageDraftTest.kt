package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.agent.AgentPendingPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TextbookPageDraftTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun routesOnlyOnePageIntoAnEditableDraft() {
        val image = folder.newFile("page.jpg")
        val draft = textbookPageDraft("第 4 页", image.absolutePath, false) { true }

        assertTrue(draft.draftOnly)
        assertTrue(draft.isCurrent())
        assertFalse(draft.keepSession)
        assertEquals(listOf(image.absolutePath), draft.images)
        assertTrue(draft.text.contains("第 4 页"))
    }

    @Test
    fun sidebarReplacesUnopenedDraftAndLeavesTheTakenImageForTheComposer() {
        val inbox = AgentPendingPrompt.LocalInbox()
        val first = folder.newFile("first.jpg")
        val second = folder.newFile("second.jpg")
        var current = true
        inbox.offer(textbookPageDraft("第 1 页", first.absolutePath, true) { current })
        inbox.offer(textbookPageDraft("第 2 页", second.absolutePath, true) { current })

        assertFalse(first.exists())
        val taken = checkNotNull(inbox.take())
        assertTrue(taken.keepSession)
        assertNull(inbox.take())
        inbox.clear()
        assertTrue(second.exists())

        current = false
        assertFalse(taken.isCurrent())
        taken.abandon()
        assertFalse(second.exists())
    }
}
