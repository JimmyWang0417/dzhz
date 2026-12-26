package com.xjtu.toolbox.agent

import android.app.Application
import android.app.Service
import android.content.Intent
import androidx.lifecycle.Lifecycle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StudyReminderServiceTest {
    @Test fun legacyTargetStringsAreReadableAndDetachedFromSubsequentSync() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences("pidai_study", android.content.Context.MODE_PRIVATE)
        prefs.edit().putString("targets", "one.app,two.app\u0000three.app").commit()
        val first = app.studyTargets()
        prefs.edit().putString("targets", "other.app").commit()
        assertEquals(setOf("one.app", "two.app", "three.app"), first)
        assertEquals(setOf("other.app"), app.studyTargets())
        prefs.edit().putInt("targets", 1).commit()
        assertEquals(emptySet<String>(), app.studyTargets())
    }

    @Test fun startOnlyAcceptsTheDisplayedSetEvenIfSyncKeepsTheSameCount() {
        val request = Intent().putStringArrayListExtra(StudyReminderService.EXTRA_TARGETS, arrayListOf("a", "b"))
        val stored = mutableSetOf("b", "a")
        val active = request.confirmedStudyTargets(stored)
        stored.remove("b")
        stored.add("c")
        assertNull(request.confirmedStudyTargets(stored))
        assertNull(request.confirmedStudyTargets(emptySet()))
        assertNull(Intent().confirmedStudyTargets(stored))
        assertEquals(setOf("a", "b"), active)
    }

    @Test fun missingAccessNeverStartsForegroundOrRestarts() {
        val app = RuntimeEnvironment.getApplication()
        app.getSharedPreferences("pidai_study", android.content.Context.MODE_PRIVATE).edit()
            .putStringSet("targets", setOf("example.game")).apply()
        val controller = Robolectric.buildService(StudyReminderService::class.java).create()
        val service = controller.get()
        try {
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(
                Intent().putStringArrayListExtra(StudyReminderService.EXTRA_TARGETS, arrayListOf("example.game")), 0, 1,
            ))
            assertFalse(StudyReminderService.running)
            assertNull(shadowOf(service).lastForegroundNotification)
        } finally {
            controller.destroy()
        }
        assertEquals(Lifecycle.State.DESTROYED, service.lifecycle.currentState)
    }
}
