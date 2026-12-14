package com.xjtu.toolbox.notification

import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.ACTION_CHECK_IN
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.ACTION_RESTORE
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.ACTION_RETURN
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.pendingAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** #866：退出演示后补发签到通知前现查预约。 */
class LibraryRestoreTest {

    @Test fun `补发取当前仍待签的那一项`() {
        assertEquals(ACTION_CHECK_IN, pendingAction(ACTION_RESTORE, setOf(ACTION_CHECK_IN)))
        assertEquals(ACTION_RETURN, pendingAction(ACTION_RESTORE, setOf(ACTION_RETURN)))
    }

    @Test fun `已签到或预约取消时不补发`() {
        assertNull(pendingAction(ACTION_RESTORE, emptySet()))
        assertNull(pendingAction(ACTION_RESTORE, setOf("取消预约")))
    }

    @Test fun `普通提醒只认自己那一项`() {
        assertEquals(ACTION_RETURN, pendingAction(ACTION_RETURN, setOf(ACTION_RETURN, ACTION_CHECK_IN)))
        assertNull(pendingAction(ACTION_CHECK_IN, setOf(ACTION_RETURN)))
    }
}
