package com.xjtu.toolbox.notification

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.PowerManager
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.library.MyBookingInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], application = Application::class)
class AutoDndSchedulerTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val nm: NotificationManager get() = requireNotNull(context.getSystemService(NotificationManager::class.java))
    private val prefs get() = context.getSharedPreferences("auto_dnd", Context.MODE_PRIVATE)

    @Before
    fun grantDndAccess() {
        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
    }

    @Test
    fun cancellingWorkerAfterRecordingArrivalOrDepartureDoesNotCancelRefresh() = runTest {
        val inside = MyBookingInfo(seatId = "A101", area = "北楼", statusText = "使用中", actionUrls = emptyMap())
        for (booking in listOf(inside, null)) {
            val gate = CompletableDeferred<Unit>()
            var completed = false
            val worker = launch(start = CoroutineStart.UNDISPATCHED) {
                val refresh = LibraryStatus.publishPresence(context, booking) {
                    assertEquals(booking != null, AutoDndScheduler.isLibraryInsideRecorded(context))
                    // 到馆时模拟状态已写入但结果还没有交回 Worker 就被取消；离馆时取消等待中的 Worker。
                    if (booking != null) cancel()
                    this@runTest.launch {
                        gate.await()
                        completed = true
                    }
                }
                requireNotNull(refresh).join()
            }
            assertFalse(completed)
            worker.cancelAndJoin()
            gate.complete(Unit)
            testScheduler.runCurrent()
            assertTrue(completed)
        }
    }

    @Test
    fun failedDndWriteRollsBackAndTheSameOwnerCanRetry() {
        var failCommit = true
        val wrapped = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val prefs = super.getSharedPreferences(name, mode)
                if (name != "auto_dnd") return prefs
                return object : SharedPreferences by prefs {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = prefs.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun putStringSet(key: String, values: Set<String>?): SharedPreferences.Editor =
                                apply { editor.putStringSet(key, values) }

                            override fun putInt(key: String, value: Int): SharedPreferences.Editor =
                                apply { editor.putInt(key, value) }

                            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor =
                                apply { editor.putBoolean(key, value) }

                            override fun commit(): Boolean {
                                if (!failCommit) return editor.commit()
                                failCommit = false
                                editor.apply() // 模拟写盘失败但内存已经更新
                                return false
                            }
                        }
                    }
                }
            }
        }

        assertFalse(AutoDndScheduler.setPluginTimerActive(wrapped, true))
        assertTrue(prefs.getStringSet("owners", emptySet()).orEmpty().isEmpty())
        assertFalse(prefs.contains("applied"))
        assertFalse(prefs.contains("switched"))
        assertFalse(prefs.contains("saved_filter"))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)

        assertTrue(AutoDndScheduler.setPluginTimerActive(wrapped, true))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
        assertTrue(AutoDndScheduler.setPluginTimerActive(wrapped, false))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
    }

    @Test
    fun newFocusRequestCanStartAfterAnOrphanedSession() {
        prefs.edit()
            .putStringSet("owners", emptySet())
            .putBoolean("applied", true)
            .putBoolean("switched", true)
            .putInt("saved_filter", NotificationManager.INTERRUPTION_FILTER_ALL)
            .commit()

        AutoDndScheduler.setPluginTimerActive(context, true)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
        AutoDndScheduler.setPluginTimerActive(context, false)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
    }

    @Test
    fun releasingLastRequestWithoutPermissionClearsOldSession() {
        AutoDndScheduler.setPluginTimerActive(context, true)
        shadowOf(nm).setNotificationPolicyAccessGranted(false)

        AutoDndScheduler.setPluginTimerActive(context, false)
        assertEquals(false, prefs.getBoolean("applied", false))

        shadowOf(nm).setNotificationPolicyAccessGranted(true)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        AutoDndScheduler.setPluginTimerActive(context, true)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
    }

    @Test
    fun recordedLibraryPresenceCanBeAppliedAndRestoredWithinTheWorker() {
        AutoDndScheduler.setEnabled(context, true)
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        shadowOf(power).setIsInteractive(false)
        val now = 0L // 校园时间 08:00

        assertFalse(AutoDndScheduler.recordLibraryPresence(context, false, now))
        assertTrue(AutoDndScheduler.recordLibraryPresence(context, true, now))
        assertEquals(now + AutoDndScheduler.LIBRARY_STALE_MS, AutoDndScheduler.apply(context, emptyList(), now))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)

        val checkedAgain = now + 60_000L
        assertTrue(AutoDndScheduler.recordLibraryPresence(context, true, checkedAgain))
        assertEquals(checkedAgain + AutoDndScheduler.LIBRARY_STALE_MS, AutoDndScheduler.apply(context, emptyList(), checkedAgain))

        assertTrue(AutoDndScheduler.recordLibraryPresence(context, false, checkedAgain))
        AutoDndScheduler.apply(context, emptyList(), checkedAgain)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
    }

    @Test
    fun leavingFocusKeepsClassOrLibraryDndActive() {
        AutoDndScheduler.setEnabled(context, true)
        val power = requireNotNull(context.getSystemService(PowerManager::class.java))
        shadowOf(power).setIsInteractive(false)
        val now = 0L // 校园时间 08:00
        prefs.edit().putBoolean("library_inside", true).putLong("library_confirmed_at", now).commit()
        assertEquals(now + AutoDndScheduler.LIBRARY_STALE_MS, AutoDndScheduler.apply(context, emptyList(), now))
        AutoDndScheduler.setPluginTimerActive(context, true)

        AutoDndScheduler.setPluginTimerActive(context, false)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)

        AutoDndScheduler.setEnabled(context, false)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
    }

    @Test
    fun legacyScheduleMarkKeepsFocusDndActiveWhenScheduleEndsFirst() {
        prefs.edit()
            .putBoolean("applied", true)
            .putInt("saved_filter", NotificationManager.INTERRUPTION_FILTER_ALL)
            .commit()
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        AutoDndScheduler.setPluginTimerActive(context, true)

        AutoDndScheduler.restore(context)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)

        AutoDndScheduler.setPluginTimerActive(context, false)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
    }

    @Test
    fun preexistingDndFilterSurvivesFocusAndRest() {
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
        AutoDndScheduler.setPluginTimerActive(context, true)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_NONE, nm.currentInterruptionFilter)

        AutoDndScheduler.setPluginTimerActive(context, false)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_NONE, nm.currentInterruptionFilter)
    }
}
