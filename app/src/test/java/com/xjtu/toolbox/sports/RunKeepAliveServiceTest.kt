package com.xjtu.toolbox.sports

import android.Manifest
import android.app.Application
import android.app.Service
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
class RunKeepAliveServiceTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun grant() = shadowOf(app).grantPermissions(
        Manifest.permission.POST_NOTIFICATIONS,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

    @Test fun coarseOnlyCannotStart() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        val events = mutableListOf<Boolean>()
        RunLease.start(app) { events += it }.invoke()
        assertEquals(listOf(false), events)
    }

    @Test fun staleCommandAndReleaseCannotStopReplacement() {
        grant()
        val events = mutableListOf<Boolean>()
        val release = RunLease.start(app) { events += it }
        val first = checkNotNull(shadowOf(app).nextStartedService)
        val replacement = RunLease.start(app) { events += it }
        val second = checkNotNull(shadowOf(app).nextStartedService)
        assertEquals(listOf(false), events)
        val service = Robolectric.buildService(RunKeepAliveService::class.java).create().get()
        assertEquals(Service.START_NOT_STICKY, service.onStartCommand(second, 0, 1))
        service.onStartCommand(first, 0, 2)
        release()
        assertEquals(listOf(false, true), events)
        service.onTaskRemoved(null)
        replacement()
        assertEquals(listOf(false, true, false), events)
    }

    @Test fun delayedStartCannotAcquireExpiredOwner() {
        grant()
        val events = mutableListOf<Boolean>()
        RunLease.start(app) { events += it }
        val intent = checkNotNull(shadowOf(app).nextStartedService)
        assertTrue(events.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(11, TimeUnit.SECONDS)
        val service = Robolectric.buildService(RunKeepAliveService::class.java).create().get()
        service.onStartCommand(intent, 0, 1)
        assertEquals(listOf(false), events)
    }

    @Test fun runningLeaseExpiresAndNeverRestarts() {
        grant()
        val events = mutableListOf<Boolean>()
        RunLease.start(app) { events += it }
        val intent = checkNotNull(shadowOf(app).nextStartedService)
        val service = Robolectric.buildService(RunKeepAliveService::class.java).create().get()
        service.onStartCommand(intent, 0, 1)
        assertEquals(listOf(true), events)
        shadowOf(Looper.getMainLooper()).idleFor(3, TimeUnit.HOURS)
        assertEquals(listOf(true, false), events)
        service.onStartCommand(intent, 0, 2)
        assertEquals(listOf(true, false), events)
    }

    @Test fun notificationStopEndsTheCurrentLeaseAndRejectsDelayedStart() {
        grant()
        val events = mutableListOf<Boolean>()
        RunLease.start(app) { events += it }
        val start = checkNotNull(shadowOf(app).nextStartedService)
        val service = Robolectric.buildService(RunKeepAliveService::class.java).create().get()
        service.onStartCommand(start, 0, 1)
        val notification = checkNotNull(shadowOf(service).lastForegroundNotification)
        val stop = notification.actions.single().actionIntent
        assertEquals(stop, notification.deleteIntent)
        stop.send()
        service.onStartCommand(checkNotNull(shadowOf(app).nextStartedService), 0, 2)
        service.onStartCommand(start, 0, 3)
        assertEquals(listOf(true, false), events)
    }

    @Test fun revokingPreciseLocationEndsAnActiveLease() {
        grant()
        val events = mutableListOf<Boolean>()
        RunLease.start(app) { events += it }
        val start = checkNotNull(shadowOf(app).nextStartedService)
        val service = Robolectric.buildService(RunKeepAliveService::class.java).create().get()
        service.onStartCommand(start, 0, 1)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(true), events)
        shadowOf(app).denyPermissions(Manifest.permission.ACCESS_FINE_LOCATION)
        shadowOf(Looper.getMainLooper()).idleFor(15, TimeUnit.SECONDS)
        assertEquals(listOf(true, false), events)
    }
}
