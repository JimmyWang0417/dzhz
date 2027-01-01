package com.xjtu.toolbox.notification

import android.app.Application
import android.content.Context
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.ACTION_CHECK_IN
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.MAX_ERROR_RETRIES
import com.xjtu.toolbox.notification.LibraryReminderWorker.Companion.readingFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 到点查预约时别处已有更晚的结果：不能当成办完了，签到和返座的提醒没有别人会补。 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class LibraryReminderReadingTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val suffix get() = AccountContext.safeSuffix()
    private val now = System.currentTimeMillis()

    private fun booking(seat: String, vararg actions: String) =
        MyBookingInfo(seatId = seat, area = "Test", statusText = "已预约", actionUrls = actions.associateWith { "u" })

    @Test
    fun supersededResultIsAskedAgainThenFallsBackToTheNewerRecord() {
        LibrarySeatStore.save(context, booking("S2", ACTION_CHECK_IN), now = now, fetchedAtMs = now - 10)
        val old = booking("S1")
        for (attempt in 0 until MAX_ERROR_RETRIES) assertNull(readingFor(context, suffix, old, now - 20, attempt))

        val last = readingFor(context, suffix, old, now - 20, MAX_ERROR_RETRIES)
        assertNotNull(last)
        assertEquals("S2", last!!.seat)
        assertTrue(ACTION_CHECK_IN in last.actions)
        assertFalse(last.fresh)
    }

    @Test
    fun currentResultIsUsedAtOnce() {
        LibrarySeatStore.save(context, booking("S2", ACTION_CHECK_IN), now = now, fetchedAtMs = now - 20)
        val reading = readingFor(context, suffix, booking("S1", ACTION_CHECK_IN), now - 10, 0)
        assertEquals("S1", reading?.seat)
        assertTrue(reading!!.fresh)
    }
}
