package com.xjtu.toolbox.agent

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.Application
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import org.xmlpull.v1.XmlPullParser
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, shadows = [StudyServiceShadow::class])
class StudyAccessibilityServiceTest {
    private val controller = Robolectric.buildService(StudyAccessibilityService::class.java).create()
    private val service = controller.get()
    private val packages = mutableListOf<String>()
    private var stopped = 0

    @After fun tearDown() {
        controller.destroy()
        assertFalse(StudyAccessibilityService.connected)
    }

    private fun connect() {
        ReflectionHelpers.callInstanceMethod<Unit>(service, "onServiceConnected")
    }

    private fun observe() = StudyAccessibilityService.observe({ packages += it }, { stopped++ })

    private fun event(name: String, type: Int = TYPE_WINDOW_STATE_CHANGED): AccessibilityEvent {
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        return AccessibilityEvent(type).apply {
            eventTime = SystemClock.uptimeMillis()
            packageName = name
        }
    }

    @Test fun requiresSystemPermissionAndOnlyRequestsWindowState() {
        val pm = service.packageManager
        val info = pm.getServiceInfo(ComponentName(service, service.javaClass), PackageManager.GET_META_DATA)
        assertEquals(Manifest.permission.BIND_ACCESSIBILITY_SERVICE, info.permission)
        val android = "http://schemas.android.com/apk/res/android"
        checkNotNull(info.loadXmlMetaData(pm, AccessibilityService.SERVICE_META_DATA)).use { xml ->
            while (xml.eventType != XmlPullParser.START_TAG) {
                check(xml.next() != XmlPullParser.END_DOCUMENT)
            }
            assertEquals("accessibility-service", xml.name)
            assertEquals(TYPE_WINDOW_STATE_CHANGED, xml.getAttributeIntValue(android, "accessibilityEventTypes", 0))
            for (attribute in listOf("isAccessibilityTool", "canRetrieveWindowContent", "canPerformGestures", "canTakeScreenshot")) {
                assertFalse(xml.getAttributeBooleanValue(android, attribute, true))
            }
        }
    }

    @Test fun explicitModeRequiresOnlyItsOwnDetectionPermission() {
        val notifications = service.getSystemService(NotificationManager::class.java)!!
        shadowOf(notifications).setNotificationsEnabled(true)
        ShadowSettings.setCanDrawOverlays(true)
        val ops = shadowOf(service.getSystemService(AppOpsManager::class.java)!!)
        fun usage(mode: Int) = ops.setMode(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), service.packageName, mode)
        usage(AppOpsManager.MODE_IGNORED)
        assertEquals(StudyAccess.ACCESSIBILITY, service.studyAccess(experimental = true))
        connect()
        assertEquals(StudyAccess.USAGE, service.studyAccess(experimental = false))
        assertEquals(StudyAccess.READY, service.studyAccess(experimental = true))
        assertEquals(0, service.serviceInfo.eventTypes)
        service.onUnbind(Intent())
        usage(AppOpsManager.MODE_ALLOWED)
        assertEquals(StudyAccess.READY, service.studyAccess(experimental = false))
        assertEquals(StudyAccess.ACCESSIBILITY, service.studyAccess(experimental = true))
        assertFalse(StudyReminderService.running)
    }

    @Test fun subscribesOnlyForSessionAndDropsStaleOrReplayedEvents() {
        connect()
        assertTrue(StudyAccessibilityService.connected)
        assertEquals(0, service.serviceInfo.eventTypes)
        val pending = event("before")
        val cancel = observe()
        assertEquals(TYPE_WINDOW_STATE_CHANGED, service.serviceInfo.eventTypes)
        service.onAccessibilityEvent(pending)
        service.onAccessibilityEvent(event("other", AccessibilityEvent.TYPE_VIEW_CLICKED))
        service.onAccessibilityEvent(event(" "))
        val current = event("game")
        service.onAccessibilityEvent(current)
        service.onAccessibilityEvent(current)
        val expired = event("expired")
        ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
        service.onAccessibilityEvent(expired)
        cancel()
        assertEquals(0, service.serviceInfo.eventTypes)
        service.onAccessibilityEvent(event("after"))
        val end = observe()
        cancel()
        service.onAccessibilityEvent(event("next"))
        end()
        assertEquals(listOf("game", "next"), packages)
        assertEquals(0, stopped)
    }

    @Test fun unavailableOrLostConnectionStopsEachObserverOnce() {
        observe()
        assertEquals(1, stopped)
        connect()
        val cancel = observe()
        service.onUnbind(Intent())
        assertFalse(StudyAccessibilityService.connected)
        service.onAccessibilityEvent(event("late"))
        cancel()
        assertTrue(packages.isEmpty())
        assertEquals(2, stopped)
        connect()
        Shadow.extract<StudyServiceShadow>(service).info = null
        observe()
        assertEquals(3, stopped)
        assertFalse(StudyAccessibilityService.connected)
    }
}

/** Robolectric 不绑定系统无障碍管理器，模拟其动态事件配置接口。 */
@Implements(AccessibilityService::class)
class StudyServiceShadow : ShadowAccessibilityService() {
    var info: AccessibilityServiceInfo? = AccessibilityServiceInfo()

    @Implementation
    protected fun getServiceInfo(): AccessibilityServiceInfo? = info

    @Implementation
    protected fun setServiceInfo(value: AccessibilityServiceInfo) {
        info = value
    }
}
