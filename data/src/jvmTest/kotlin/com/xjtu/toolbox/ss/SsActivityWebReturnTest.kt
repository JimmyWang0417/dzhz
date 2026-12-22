package com.xjtu.toolbox.ss

import com.xjtu.toolbox.nav.PendingBrowserReturn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SsActivityWebReturnTest {
    @Test fun pickerResumeWhileBrowserCoversActivityDoesNotConsumeReturn() {
        val pending = PendingBrowserReturn { 1L }
        assertNull(pending.take(visible = true, resumed = true))
        assertTrue(pending.mark("attachment", "attachment"))
        assertNull(pending.take(visible = false, resumed = false))
        assertNull(pending.take(visible = false, resumed = true))
        assertEquals("attachment", pending.take(visible = true, resumed = true))
        assertNull(pending.take(visible = true, resumed = true))
    }

    @Test fun stackPopWithoutPauseAndExternalReturnBothRecheckEvenIfUserCancelled() {
        val pending = PendingBrowserReturn { 2L }
        assertTrue(pending.mark("group", "group"))
        assertNull(pending.take(visible = false, resumed = true))
        assertEquals("group", pending.take(visible = true, resumed = true))
        assertTrue(pending.mark("group", "group"))
        assertNull(pending.take(visible = true, resumed = false))
        assertEquals("group", pending.take(visible = true, resumed = true))
        assertNull(pending.take(visible = true, resumed = true))
    }

    @Test fun staleSheetAndAccountCallbacksCannotOpenOrRefreshAnActivity() {
        var epoch = 1L
        val pending = PendingBrowserReturn { epoch }
        assertFalse(pending.mark("old", null))
        assertFalse(pending.mark("old", "new"))
        assertFalse(pending.mark("", ""))
        assertTrue(pending.mark("same", "same"))
        epoch++
        assertFalse(pending.isCurrent())
        assertNull(pending.take(visible = true, resumed = true))
        assertFalse(pending.mark("same", "same"))
        epoch++
        assertNull(pending.take(visible = true, resumed = true))
    }
}
