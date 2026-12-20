package com.xjtu.toolbox.notification

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.main.acceptsLmsReminder
import com.xjtu.toolbox.main.openLaunchRoute
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class LmsMessageNotificationTest {
    @Test fun differentGroupsRetainTheirOwnTapTarget() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppNotificationChannels.ensureChannels(app)
        val targets = mapOf(
            "homework" to AppRoute.Lms(7, 42),
            "exam" to AppRoute.Lms(7, -42),
            "bulletin" to AppRoute.Lms(bulletinId = 42),
        )
        targets.forEach { (group, route) ->
            assertTrue(ReminderNotifier.notifyLmsMessages(app, group, group, listOf("提醒"), route, "A"))
        }
        // 全部发布后再解析，才能检测 FLAG_UPDATE_CURRENT 覆盖其他组的 extras。
        val active = checkNotNull(app.getSystemService(NotificationManager::class.java)).activeNotifications
        targets.forEach { (group, route) ->
            val notification = active.single { it.notification.channelId == AppNotificationChannels.lmsChannel(group) }.notification
            val intent = shadowOf(notification.contentIntent).savedIntent
            assertTrue(MainActivity.isInternalLaunchIntent(intent))
            val id = checkNotNull(intent.getStringExtra(MainActivity.EXTRA_LAUNCH_ROUTE))
            assertEquals(route, appRouteOf(id))
            val recipient = checkNotNull(MainActivity.lmsRecipient(intent, appRouteOf(id)))
            assertEquals("A", recipient)
            assertTrue(acceptsLmsReminder(recipient, "A", "A"))
            assertFalse(acceptsLmsReminder(recipient, "B", "B"))
            assertFalse(acceptsLmsReminder(recipient, "A", "B"))
            assertFalse(acceptsLmsReminder(recipient, "B", "A"))
            assertFalse(acceptsLmsReminder(recipient, "A", null))
            assertFalse(acceptsLmsReminder(recipient, null, "A"))
        }
    }

    @Test fun sameGroupRepostDoesNotRetargetEarlierTap() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        AppNotificationChannels.ensureChannels(app)
        val manager = checkNotNull(app.getSystemService(NotificationManager::class.java))
        fun post(id: Int, recipient: String): android.app.PendingIntent {
            val route = AppRoute.Lms(bulletinId = id)
            assertTrue(ReminderNotifier.notifyLmsMessages(app, "bulletin", "公告", listOf("提醒"), route, recipient))
            return manager.activeNotifications.single().notification.contentIntent
        }

        val first = post(42, "account-one")
        val next = post(43, "account-one")
        val switched = post(44, "account-two")
        assertNotEquals(first, next)
        assertNotEquals(next, switched)
        for ((pending, id, account) in listOf(
            Triple(first, 42, "account-one"), Triple(next, 43, "account-one"), Triple(switched, 44, "account-two"),
        )) {
            val intent = shadowOf(pending).savedIntent
            assertTrue(MainActivity.isInternalLaunchIntent(intent))
            assertFalse(intent.action.orEmpty().contains(account))
            val route = appRouteOf(checkNotNull(intent.getStringExtra(MainActivity.EXTRA_LAUNCH_ROUTE)))
            assertEquals(AppRoute.Lms(bulletinId = id), route)
            assertEquals(account, MainActivity.lmsRecipient(intent, route))
        }
    }

    @Test fun staleTapOpensOnlyHomeAndSkipsAcknowledgment() {
        val bulletin = AppRoute.Lms(7, bulletinId = 42)
        var acknowledgments = 0
        fun open(recipient: String?, session: String?, active: String?, route: AppRoute = bulletin): AppRoute {
            val opened = mutableListOf<AppRoute>()
            openLaunchRoute(route, recipient, session, { active }, opened::add) { acknowledgments++ }
            return opened.single()
        }

        assertEquals(AppRoute.Lms(), open("A", "B", "B"))
        assertEquals(AppRoute.Lms(), open("A", "A", "B"))
        assertEquals(AppRoute.Lms(), open("A", null, "A"))
        assertEquals(AppRoute.Lms(), open("", "A", "A"))
        val widget = AppRoute.Lms(7, 42)
        assertEquals(widget, open(null, "B", "B", widget))
        assertEquals(0, acknowledgments)
        assertEquals(bulletin, open("A", "A", "A"))
        assertEquals(1, acknowledgments)
    }

    @Test fun onlyAcknowledgesAfterSuccessfulNavigationWithSameAccount() {
        val bulletin = AppRoute.Lms(7, bulletinId = 42)
        val calls = mutableListOf<String>()
        fun tap(opened: Boolean, accountAfterOpen: String) {
            var active = "A"
            openLaunchRoute(bulletin, "A", "A", { active }, { route ->
                assertEquals(bulletin, route)
                calls.add("open")
                active = accountAfterOpen
                opened
            }) { calls.add("ack") }
        }

        tap(false, "A") // 路由因离线、缺少凭据等拒绝
        tap(true, "B") // 落地时已切号
        assertEquals(listOf("open", "open"), calls)
        tap(true, "A")
        assertEquals(listOf("open", "open", "open", "ack"), calls)
    }

    @Test fun unboundTargetedReminderCannotAcknowledgeForAnyAccount() {
        val app = RuntimeEnvironment.getApplication()
        val bulletin = AppRoute.Lms(bulletinId = 42)
        val legacy = MainActivity.internalLaunchIntent(app, bulletin.id)
        val recipient = checkNotNull(MainActivity.lmsRecipient(legacy, bulletin))
        assertFalse(acceptsLmsReminder(recipient, "B", "B"))
        assertFalse(acceptsLmsReminder(recipient, "", ""))
        for (route in listOf(AppRoute.Lms(), AppRoute.Lms(7), AppRoute.Lms(7, 42))) {
            val ordinary = MainActivity.internalLaunchIntent(app, route.id)
            assertNull(MainActivity.lmsRecipient(ordinary, route))
        }
    }
}
