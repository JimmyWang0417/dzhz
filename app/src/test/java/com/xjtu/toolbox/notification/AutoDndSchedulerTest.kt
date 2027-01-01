package com.xjtu.toolbox.notification

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.PowerManager
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.library.LibrarySeatStore
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.util.CampusZoneId
import java.time.ZonedDateTime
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
import org.junit.Assert.assertNull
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

    private fun enable(interactive: Boolean = false) {
        AutoDndScheduler.setEnabled(context, true)
        shadowOf(requireNotNull(context.getSystemService(PowerManager::class.java))).setIsInteractive(interactive)
    }

    private val course = CourseItem(
        courseName = "Course name", location = "Room 101", weekBits = "11", dayOfWeek = 1,
        startSection = 1, endSection = 2, courseCode = "DEMO",
    )
    private fun lesson(start: Long = 0L) = DynamicScheduleItem(course, start, start + 45 * 60_000L, 480, 525)

    @Test
    fun aLitScreenDefersOnlyOnceAndRespectsTheLastBoundary() {
        enable(interactive = true)
        val items = listOf(lesson())
        assertEquals(120_000L, AutoDndScheduler.apply(context, items, 0L))
        assertEquals(120_000L, AutoDndScheduler.apply(context, items, 95_000L))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
        assertEquals(48 * 60_000L, AutoDndScheduler.apply(context, items, 120_000L))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
        AutoDndScheduler.apply(context, items, 48 * 60_000L)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
        val later = 60 * 60_000L
        assertEquals(later + 48 * 60_000L, AutoDndScheduler.apply(context, listOf(lesson(later)), later + 47 * 60_000L))
    }

    @Test
    fun screenOffBeforeTheDeadlineStartsLibraryDndImmediately() {
        enable(interactive = true)
        AutoDndScheduler.recordLibraryPresence(context, true, 0L)
        assertEquals(120_000L, AutoDndScheduler.apply(context, emptyList(), 0L))
        enable(interactive = false)
        AutoDndScheduler.apply(context, emptyList(), 1_000L)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
    }

    @Test
    fun otherRuleEndingDoesNotBlockClassesOrLibraryButManualOffIsRespected() {
        enable()
        for (library in listOf(false, true)) {
            val items = if (library) emptyList() else listOf(lesson())
            AutoDndScheduler.recordLibraryPresence(context, library, 0L)
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
            assertEquals(DndSession.OTHER_DND_RETRY_MS, AutoDndScheduler.apply(context, items, 0L))
            assertEquals(NotificationManager.INTERRUPTION_FILTER_NONE, nm.currentInterruptionFilter)
            assertFalse(prefs.getBoolean("applied", false))
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            AutoDndScheduler.apply(context, items, 120_000L)
            assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            AutoDndScheduler.apply(context, items, 180_000L)
            assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)
            AutoDndScheduler.restore(context)
        }
    }

    @Test
    fun missedEndDoesNotCarryManualOffOverToNextDay() {
        enable()
        AutoDndScheduler.apply(context, listOf(lesson()), 0L)
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        val tomorrow = 86_400_000L
        AutoDndScheduler.apply(context, listOf(lesson(tomorrow)), tomorrow)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
    }

    @Test
    fun otherDndEndingWakesTheWaitingSessionUnlessTheUserTurnedItOffOnScreen() {
        for (byUser in listOf(false, true)) {
            enable()
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE)
            AutoDndScheduler.apply(context, listOf(lesson()), 0L)
            enable(interactive = byUser)
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
            var refreshed = false
            AutoDndScheduler.onFilterChanged(context) { refreshed = true }
            assertEquals(!byUser, refreshed)
            enable()
            AutoDndScheduler.apply(context, listOf(lesson()), 60_000L)
            assertEquals(
                if (byUser) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY,
                nm.currentInterruptionFilter,
            )
            AutoDndScheduler.restore(context)
        }
    }

    @Test
    fun libraryDndComesBackWhenPresenceIsConfirmedAfterExpiring() {
        enable()
        AutoDndScheduler.recordLibraryPresence(context, true, 0L, "one")
        AutoDndScheduler.apply(context, emptyList(), 0L, "one")
        val expired = AutoDndScheduler.LIBRARY_STALE_MS
        AutoDndScheduler.apply(context, emptyList(), expired, "one")
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)

        // 过期后仍要去问一次，问过就不重复；别的账号不问
        assertFalse(AutoDndScheduler.takeLibraryRefresh(context, expired, "two"))
        assertTrue(AutoDndScheduler.takeLibraryRefresh(context, expired, "one"))
        assertFalse(AutoDndScheduler.takeLibraryRefresh(context, expired + 1, "one"))

        AutoDndScheduler.recordLibraryPresence(context, true, expired + 60_000L, "one")
        AutoDndScheduler.apply(context, emptyList(), expired + 60_000L, "one")
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
    }

    @Test
    fun stateWrittenByOlderVersionsIsTakenOver() {
        enable()
        // 旧版把勿扰切上去了：升级后仍由本应用还原
        prefs.edit().putBoolean("applied", true).putInt("saved_filter", NotificationManager.INTERRUPTION_FILTER_ALL).commit()
        nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        AutoDndScheduler.apply(context, emptyList(), 0L)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)

        // 旧版只登记、没切：升级后不能继续当作已处理
        prefs.edit().putStringSet("owners", setOf("schedule")).commit()
        AutoDndScheduler.apply(context, listOf(lesson()), 0L)
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
    }

    @Test
    fun legacyLibraryPresenceNeedsFreshEvidenceFromTheSameAccountAndCannotBeExtended() {
        enable()
        val at = 60_000L
        val now = at + 60_000L
        prefs.edit().putBoolean("library_inside", true).putLong("library_confirmed_at", at).commit()
        val previous = AccountContext.activeAccountId
        try {
            AccountContext.activeAccountId = "one"
            val booking = MyBookingInfo(seatId = "S1", area = "Test", statusText = "使用中", actionUrls = emptyMap())
            LibrarySeatStore.save(context, booking, now = now)
        } finally {
            AccountContext.activeAccountId = previous
        }

        assertNull(AutoDndScheduler.apply(context, emptyList(), now, "two"))
        assertFalse(AutoDndScheduler.isLibraryVisitOpen(context, now, "two"))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_ALL, nm.currentInterruptionFilter)

        assertEquals(at + AutoDndScheduler.LIBRARY_STALE_MS, AutoDndScheduler.apply(context, emptyList(), now, "one"))
        assertEquals(NotificationManager.INTERRUPTION_FILTER_PRIORITY, nm.currentInterruptionFilter)
        assertNull(AutoDndScheduler.libraryInsideUntil(context, now, "two"))
    }

    @Test
    fun libraryPresenceCannotCrossClosingTimeMidnightOrAccounts() {
        val at = 890 * 60_000L // 22:50 campus time
        AutoDndScheduler.recordLibraryPresence(context, true, at, "one")
        assertEquals(900 * 60_000L, AutoDndScheduler.libraryInsideUntil(context, at, "one"))
        assertNull(AutoDndScheduler.libraryInsideUntil(context, at, "two"))
        assertNull(AutoDndScheduler.libraryInsideUntil(context, at + 70 * 60_000L, "one"))
    }

    @Test
    fun backgroundConfirmationSupersedesOnlyTheObservedSeat() {
        val suffix = AccountContext.safeSuffix()
        val booking = MyBookingInfo(seatId = "S1", area = "Test", statusText = "已预约", actionUrls = emptyMap())
        LibrarySeatStore.save(context, booking, now = 100L)
        LibrarySeatStore.markArrivalChecked(context, suffix, 101L)
        assertNull(LibrarySeatStore.pendingArrival(context, suffix))
        LibrarySeatStore.save(context, booking.copy(seatId = "S2"), now = 102L)
        assertEquals("S2", LibrarySeatStore.pendingArrival(context, suffix)?.seat)
    }

    @Test
    fun bookingAskedBeforeAUserActionIsDroppedAsAWhole() {
        val booking = MyBookingInfo(seatId = "S1", area = "Test", statusText = "已预约", actionUrls = emptyMap())
        LibrarySeatStore.save(context, booking, now = 100L)
        LibrarySeatStore.saveTimer(context, null, fromLocalAction = true, actionAtMs = 200L)
        assertFalse(LibrarySeatStore.save(context, booking.copy(seatId = "S2"), now = 300L, fetchedAtMs = 150L))
        assertEquals("S1", LibrarySeatStore.load(context)?.seat)
        // 取消之后，更早发出的查询不能把座位带回来
        assertTrue(LibrarySeatStore.save(context, null, now = 400L, fetchedAtMs = 350L))
        assertFalse(LibrarySeatStore.save(context, booking, now = 500L, fetchedAtMs = 300L))
        assertNull(LibrarySeatStore.load(context))
    }

    @Test
    fun packageChangeKeepsOnlyPerAccountDndTimesUntilFreshSchedule() {
        val now = ZonedDateTime.of(2026, 11, 2, 7, 50, 0, 0, CampusZoneId)
        val at = now.toInstant().toEpochMilli()
        val term = "2026-2027-1"
        val start = kotlinx.datetime.LocalDate(2026, 11, 2)
        val cache = DataCache(context, "one")
        ScheduleCache.writeCurrentTerm(cache, term)
        ScheduleCache.writeStartDate(cache, term, start)
        ScheduleCache.writeOptimizedCourses(cache, term, listOf(course))
        cache.put("unrelated", "old")
        DataCache.clearIfPackageChanged(context) { DndUpgradeSchedule.capture(it, now) }
        assertNull(cache.get("unrelated"))
        assertNull(ScheduleCache.readCurrentTerm(cache))
        assertNull(DataCache(context, "two").get(DndUpgradeSchedule.KEY))
        val json = requireNotNull(cache.get(DndUpgradeSchedule.KEY))
        assertFalse(json.contains(course.courseName))
        assertFalse(json.contains("Room 101"))
        val saved = requireNotNull(DndUpgradeSchedule.read(cache, null, null, false, true, at))
        assertEquals(at + 10 * 60_000L, saved.times.single().first)
        assertNull(DndUpgradeSchedule.read(cache, term, start, true, true, at))
        assertNull(cache.get(DndUpgradeSchedule.KEY))
        cache.put(DndUpgradeSchedule.KEY, json)
        assertNull(DndUpgradeSchedule.read(cache, null, null, false, true, saved.expires))
        cache.put(DndUpgradeSchedule.KEY, json)
        assertNull(DndUpgradeSchedule.read(cache, "new", null, false, true, at))
    }
}
