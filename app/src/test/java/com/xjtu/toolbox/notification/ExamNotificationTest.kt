package com.xjtu.toolbox.notification

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.initAndroidPlatform
import com.xjtu.toolbox.platform.initDataPlatform
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExamNotificationTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val owner = "exam-notice-" + UUID.randomUUID()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val shown get() = manager.activeNotifications.toList()

    @Before fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        initAndroidPlatform(app)
        initDataPlatform(app)
        app.getSharedPreferences("timed_reminder_retry", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppNotificationChannels.ensureChannels(app)
        AccountStore().upsert(Account(owner, "synthetic-pw"), setActive = true)
        ReminderStore.setEnabled(ReminderKind.SCHEDULE, true)
        val cache = DataCache(app, owner)
        ScheduleCache.writeCurrentTerm(cache, "2029-2030-1", confirmed = true)
        ScheduleCache.writeExams(cache, "2029-2030-1", listOf(ExamItem("高等数学", "MATH", "2030-01-08", "09:00-11:00", "主楼A-101", "12")))
    }

    @After fun tearDown() {
        AppLocale.overrideForTest(null)
        ReminderStore.setEnabled(ReminderKind.SCHEDULE, false)
        AccountStore().list().forEach { AccountStore().remove(it.accountId) }
    }

    private fun notice(text: String, day: Int = 22) = ExamReminderPlan.Notice(
        LocalDate(2026, 12, day), ReminderMessage(ReminderMessage.EXAM, "9:00 考试：高等数学", text, AppRoute.Schedule),
        until = System.currentTimeMillis() + 3_600_000L, due = setOf("x"),
    )

    private fun at(time: String) = campusEpochMsOf(LocalDateTime.parse("2030-01-$time"))

    private fun sync(time: String, context: Context = app) = TimedReminderAlarms.syncExams(context, owner, at(time))

    private fun alertsOnce(notification: Notification) = notification.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0

    @Test fun `同一天只占一条，换文字不响，到开考由系统撤掉`() {
        assertTrue(ReminderNotifier.notifyExam(app, owner, notice("1 小时内")))
        assertFalse(alertsOnce(shown.single().notification))
        ReminderNotifier.updateExam(app, owner, notice("半小时内"))
        val updated = shown.single().notification
        assertEquals("半小时内", updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(alertsOnce(updated))
        assertTrue(updated.timeoutAfter in 1L..3_600_000L)
    }

    @Test fun `用户划掉后换文字不再放回去，取消的和换账号的撤掉`() {
        ReminderNotifier.updateExam(app, owner, notice("半小时内"))
        assertTrue(shown.isEmpty())

        ReminderNotifier.notifyExam(app, owner, notice("1 天内"))
        ReminderNotifier.notifyExam(app, owner, notice("3 天内", day = 24))
        ReminderNotifier.cancelExamsExcept(app, listOf(notice("3 天内", day = 24)))
        assertEquals("3 天内", shown.single().notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        ReminderNotifier.cancelTimedExcept(app, "exam-notice-b")
        assertTrue(shown.isEmpty())
    }

    @Test fun `到点响一次，半小时时换文字，关掉提醒就撤下也不再叫醒`() {
        assertEquals(at("08T08:30"), sync("08T08:00"))
        assertEquals("1月8日 9:00 考试：高等数学", shown.single().notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertFalse(alertsOnce(shown.single().notification))
        sync("08T08:30")
        assertTrue(alertsOnce(shown.single().notification))
        ReminderStore.setEnabled(ReminderKind.SCHEDULE, false)
        assertNull(sync("08T08:31"))
        assertTrue(shown.isEmpty())
    }

    @Test fun `划掉以后，半小时那次不再冒出来`() {
        sync("08T08:00")
        manager.cancelAll()
        assertNull(sync("08T08:30"))
        assertTrue(shown.isEmpty())
    }

    @Test fun `没有权限或渠道被关时不算响过，重新打开后补上`() {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertNull(sync("07T20:00"))
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        sync("07T20:30")
        assertEquals(1, shown.size)

        manager.cancelAll()
        val channel = manager.getNotificationChannel(AppNotificationChannels.CHANNEL_APP)
        channel.importance = NotificationManager.IMPORTANCE_NONE
        assertNull(sync("08T08:00"))
        assertTrue(shown.isEmpty())
        channel.importance = NotificationManager.IMPORTANCE_DEFAULT
        sync("08T08:10")
        assertEquals(1, shown.size)
    }

    @Test fun `排期出错时过一刻钟再试，不丢掉这一次`() {
        val broken = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File = error("storage unavailable")
        }
        assertEquals(at("08T08:15"), sync("08T08:00", broken))
        assertTrue(shown.isEmpty())
        sync("08T08:15")
        assertEquals(1, shown.size)
    }

    @Test fun `连着出错四次后改为一小时一次，成功后重新算`() {
        val broken = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File = error("storage unavailable")
        }
        fun delay() = sync("06T10:00", broken)!! - at("06T10:00")
        val quarter = 15 * 60_000L
        assertEquals(listOf(quarter, quarter, quarter, 4 * quarter, 4 * quarter), List(5) { delay() })
        // 这时已经有排好的计划：重试再慢也不错过后面的时刻
        sync("06T10:00")
        assertEquals(quarter, delay())
        repeat(4) { delay() }
        assertEquals(at("07T20:00"), sync("07T19:50", broken))
    }

    @Test fun `读账号或收旧通知时出错，也要排下一次`() {
        val broken = object : ContextWrapper(app) {
            override fun getSystemService(name: String): Any =
                if (name == Context.NOTIFICATION_SERVICE) error("service unavailable") else super.getSystemService(name)!!
        }
        assertEquals(at("08T08:15"), TimedReminderAlarms.nextWakeup(broken, at("08T08:00")))
    }
}
