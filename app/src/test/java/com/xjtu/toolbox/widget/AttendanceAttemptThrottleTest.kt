package com.xjtu.toolbox.widget

import android.app.Application
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** #861：手动入口写下的尝试记录（含模式）同样拦住紧跟的自动补查。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AttendanceAttemptThrottleTest {

    @Test fun `手动查询失败后同模式的自动补查五分钟内被拦下`() {
        val context = RuntimeEnvironment.getApplication()
        AttendanceWidgetSync.recordAttempt(context, now = 1_000)
        assertTrue(AttendanceWidgetSync.autoBlocked(context, now = 1_000 + 60_000))
        assertFalse(AttendanceWidgetSync.autoBlocked(context, now = 1_000 + 5 * 60_000))
    }
}
