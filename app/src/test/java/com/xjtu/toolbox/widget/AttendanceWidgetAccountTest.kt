package com.xjtu.toolbox.widget

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 刷卡记录与「上次查询」只存一份不分账号，切号后不能拿上一个人的显示。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AttendanceWidgetAccountTest {

    @Test fun recordOfAnotherAccountIsNotShown() {
        val context = RuntimeEnvironment.getApplication()
        // 键名同 AttendanceWidgetSync 里 saveStreams 写的那几个
        context.getSharedPreferences("attendance_widget_sync", Context.MODE_PRIVATE).edit()
            .putString("swipe_day", "2026-12-16")
            .putInt("swipe_minute", 8 * 60 + 5)
            .putString("swipe_location", "主楼A")
            .putLong("last_check_at", 1_000L)
            .putString("last_check_account", "a")
            .commit()

        assertEquals(1_000L, AttendanceWidgetSync.lastCheckAt(context, "a"))
        assertEquals("主楼A", AttendanceWidgetSync.todaySwipe(context, "2026-12-16", "a")?.location)

        assertEquals(0L, AttendanceWidgetSync.lastCheckAt(context, "b"))
        assertNull(AttendanceWidgetSync.todaySwipe(context, "2026-12-16", "b"))
        assertEquals(0L, AttendanceWidgetSync.lastCheckAt(context, null))
        assertNull(AttendanceWidgetSync.todaySwipe(context, "2026-12-16", null))
    }
}
