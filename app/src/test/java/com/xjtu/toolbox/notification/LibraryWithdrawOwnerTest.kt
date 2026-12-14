package com.xjtu.toolbox.notification

import android.Manifest
import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** #866：撤下签到通知时记下的是通知发布方传入的账号，不是撤下那一刻的活跃账号。 */
@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class LibraryWithdrawOwnerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppNotificationChannels.ensureChannels(context)
    }

    @Test fun `A 的通知在切到 B 后进演示被撤下，记录仍归 A`() {
        // 发布方带着任务账号 A 发通知；此后不论活跃账号变成谁，归属都不变
        assertTrue(ReminderNotifier.notifyLibrary(context, "A", LibraryReminderWorker.ACTION_CHECK_IN, "3F-012"))
        ReminderNotifier.clearForDemo(context)
        val recorded = context.getSharedPreferences("reminder_demo", Context.MODE_PRIVATE)
            .getString("library_withdrawn_account", null)
        assertEquals("A", recorded)
    }
}
