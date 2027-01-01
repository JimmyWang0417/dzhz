package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.liveview.CampusLiveActivityPolicy
import com.xjtu.toolbox.notification.TimedReminders
import com.xjtu.toolbox.notification.ExamReminders
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.todayScheduleItems
import com.xjtu.toolbox.schedule.HolidayCalendar
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.widget.ScheduleCards
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * Single priority-arbitrated coordinator for all 6 HarmonyOS LiveView scenarios:
 * SportsRun > LibrarySeat > ShuttleBus > UpcomingExam > VenueBooking > NextClass
 * (including back-to-back cross-classroom `Flight` transitions with local `CampusMaps` walk hints).
 *
 * Reads only local caches / stores — zero network requests, zero PII.
 */
internal object KtorCampusLiveActivity {
    private const val IDLE_TICK_MS = 30_000L
    private const val RUN_TICK_MS = 5_000L
    private const val PREFS_NAME = "library_countdown"
    private const val PREFS_KEY_ENABLED = "enabled"

    fun isLibraryCountdownEnabled(): Boolean =
        com.xjtu.toolbox.platform.keyValueStore(PREFS_NAME).getBoolean(PREFS_KEY_ENABLED, true)

    fun setLibraryCountdownEnabled(enabled: Boolean) {
        com.xjtu.toolbox.platform.keyValueStore(PREFS_NAME).putBoolean(PREFS_KEY_ENABLED, enabled)
        notifyChanged()
    }

    private val activeRunFlow = MutableStateFlow<Pair<String, CampusLiveActivityPolicy.Snapshot.SportsRun>?>(null)
    private val refreshTicks = MutableStateFlow(0L)

    fun notifyChanged() {
        refreshTicks.value++
    }

    fun setActiveRun(accountId: String, run: CampusLiveActivityPolicy.Snapshot.SportsRun?) {
        if (run != null) activeRunFlow.value = accountId to run
        else if (activeRunFlow.value?.first == accountId) activeRunFlow.value = null
    }

    fun clearActiveRun() {
        activeRunFlow.value = null
    }

    internal val currentActiveRun: Pair<String, CampusLiveActivityPolicy.Snapshot.SportsRun>?
        get() = activeRunFlow.value

    internal val changes: kotlinx.coroutines.flow.Flow<Long>
        get() = combine(refreshTicks, activeRunFlow) { tick, _ -> tick }

    internal suspend fun syncOnce(workspace: KtorWorkspace) {
        if (workspace.isDemo || workspace.isGuest || !workspace.isCurrent()) return
        val now = Clock.System.now()
        val nowMs = now.toEpochMilliseconds()
        val campusNow = now.toLocalDateTime(CampusTimeZone)
        val nowMinute = campusNow.hour * 60 + campusNow.minute
        val accountId = workspace.accountId

        val activeRun = activeRunFlow.value?.takeIf { it.first == accountId }?.second
        val librarySeat = if (isLibraryCountdownEnabled()) {
            CampusLiveActivityPolicy.fromLibraryTimer(
                workspace.platform.notifications.loadLibraryTimer(accountId),
                nowMs,
            )
        } else null
        val timed = runCatching { TimedReminders.all(accountId, nowMs) }.getOrDefault(emptyList())
        val buses = CampusLiveActivityPolicy.busesFromTimedReminders(timed, campusNow.date, nowMs)
        val venues = CampusLiveActivityPolicy.venuesFromTimedReminders(timed, campusNow.date, nowMs)

        val showClasses = com.xjtu.toolbox.notification.DynamicSchedulePreferences().enabled
        val (classes, exams) = withContext(Dispatchers.Default) {
            runCatching {
                val files = workspace.privateStorage
                files.reloadExternal()
                val cache = KeyValueScheduleCacheStore(files.cacheStore())
                val agenda = TermAgenda.load(cache, files.customCourses, accountId, rememberCourseNames = false)
                if (agenda != null && agenda.synced) {
                    val holidays = HolidayCalendar { null }.peekCached(cache).keys
                    val todayItems = todayScheduleItems(agenda.courses, agenda.start, now, holidays)
                    val classCandidates = todayItems
                        .filter { !it.isAgenda }
                        .map { item ->
                            CampusLiveActivityPolicy.ClassCandidate(
                                courseName = item.course.courseName,
                                location = item.course.location,
                                startMinuteOfDay = item.startMinute,
                                endMinuteOfDay = item.endMinute,
                            )
                        }
                    val examCandidates = CampusLiveActivityPolicy.examsFromSchedule(
                        ScheduleCache.readExams(cache, agenda.termCode).orEmpty(),
                        campusNow.date,
                    )
                    classCandidates to examCandidates
                } else {
                    emptyList<CampusLiveActivityPolicy.ClassCandidate>() to emptyList()
                }
            }.getOrElse {
                if (it is CancellationException) throw it
                emptyList<CampusLiveActivityPolicy.ClassCandidate>() to emptyList()
            }
        }

        if (!workspace.isCurrent()) return
        val snapshot = CampusLiveActivityPolicy.resolve(
            isDemoOrGuest = false,
            nowMinuteOfDay = nowMinute,
            classes = if (showClasses) classes else emptyList(),
            activeRun = activeRun,
            librarySeat = librarySeat,
            buses = buses,
            exams = exams,
            showExamPlace = ScheduleCards.showExamPlace(),
            venues = venues,
        )
        runCatching {
            workspace.platform.notifications.syncCampusLiveActivity(snapshot, nowMs)
        }.onFailure { if (it is CancellationException) throw it }
    }

    internal fun tickIntervalMs(accountId: String): Long =
        if (activeRunFlow.value?.first == accountId) RUN_TICK_MS else IDLE_TICK_MS
}

@Composable
internal fun KtorCampusLiveActivityEffect(workspace: KtorWorkspace, lifecycle: Lifecycle) {
    if (workspace.isDemo || workspace.isGuest) return
    DisposableEffect(workspace) {
        onDispose {
            KtorCampusLiveActivity.setActiveRun(workspace.accountId, null)
            workspace.platform.notifications.clearCampusLiveActivityOnExit()
        }
    }
    LaunchedEffect(workspace, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                while (isActive && workspace.isCurrent()) {
                    delay(KtorCampusLiveActivity.tickIntervalMs(workspace.accountId))
                    KtorCampusLiveActivity.notifyChanged()
                }
            }
            launch {
                combine(KtorSignals.scheduleRevision, workspace.noticeDelivery.campus.switches) { revision, kinds ->
                    revision to kinds
                }.conflate().collect {
                    try {
                        syncExamReminders(workspace)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Preserve the last scheduled set on read failure. Retry on resume or a schedule change.
                    }
                }
            }
            KtorCampusLiveActivity.changes.conflate().collect {
                KtorCampusLiveActivity.syncOnce(workspace)
            }
        }
    }
}

private suspend fun syncExamReminders(workspace: KtorWorkspace) {
    if (!workspace.isLoggedIn || workspace.isDemo || !CampusWatch.eligible(workspace.accountId)) return
    val now = Clock.System.now().toEpochMilliseconds()
    val plan = withContext(Dispatchers.IO) {
        val state = ReminderState()
        val enabled = state.isEnabled(ReminderKind.SCHEDULE)
        if (enabled) workspace.privateStorage.reloadExternal()
        workspace.accounts.withIdentityLock {
            if (!workspace.isCurrent()) return@withIdentityLock null
            val exams = if (!enabled) emptyList() else {
                val reminders = ExamReminders(workspace.accountId, state)
                reminders.refresh(workspace.cache, now)
                reminders.exams
            }
            enabled to exams
        }
    } ?: return
    if (!workspace.isCurrent()) return
    // The exam preference does not opt users into course or custom event alerts.
    workspace.scheduleNotifications.syncProxyRemindersFromSchedule(
        courses = emptyList(), termStart = null, exams = plan.second, holidays = emptySet(),
        nowMs = now, enabled = plan.first, current = workspace::isCurrent,
    )
}
