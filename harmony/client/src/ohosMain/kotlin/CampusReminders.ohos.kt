package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.readReminderSchedule
import com.xjtu.toolbox.account.reminderBalance
import com.xjtu.toolbox.account.reminderCompletedHomework
import com.xjtu.toolbox.account.reminderGrades
import com.xjtu.toolbox.account.reminderLmsNotifications
import com.xjtu.toolbox.account.reminderLmsTodos
import com.xjtu.toolbox.account.reminderTimetable
import com.xjtu.toolbox.auth.withReminderSession
import com.xjtu.toolbox.notification.*
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.platform.FileStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class CampusReminderBinding(private val agent: PhoneAgent) {
    private val lock = Mutex()
    private val state by lazy { ReminderState() }
    val switches = MutableStateFlow<Set<ReminderKind>?>(null)

    suspend fun reconcile(kind: ReminderKind? = null, enabled: Boolean = false) = lock.withLock {
        if (!agent.isCurrentAccount()) return@withLock
        try {
            val plan = withContext(Dispatchers.IO) {
                if (kind != null && CampusWatch.eligible(agent.accountId)) mobileAccounts.withIdentityLock {
                    if (agent.isCurrentAccount()) state.setEnabled(kind, enabled)
                }
                val tasks = CampusReminderWork(state).plan(agent.accountId)
                switches.value = ReminderKind.entries.filter(state::isEnabled).toSet()
                tasks
            }
            if (!agent.isCurrentAccount()) return@withLock
            if (kind == null || kind == ReminderKind.LIBRARY) try {
                withContext(Dispatchers.IO) {
                    reconcileLibraryReminders(agent.accountId, agent::isCurrentAccount)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (agent.isCurrentAccount()) Host.notify("系统未能更新图书馆提醒计划")
            }
            if (!agent.isCurrentAccount()) return@withLock
            if (kind == null || kind == ReminderKind.SWIPE) try {
                withContext(Dispatchers.IO) {
                    reconcileSwipeReminders(agent.accountId, agent::isCurrentAccount)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (agent.isCurrentAccount()) Host.notify("系统未能更新刷卡提醒计划")
            }
            if (!agent.isCurrentAccount()) return@withLock
            if (kind != null && !enabled) {
                CampusWatch.entries.flatMap { it.notificationIds(kind) }.forEach {
                    Host.post("scheduleNoticeCancel", it.toString())
                }
                if (kind == ReminderKind.SWIPE) cancelSwipeNotice()
            }
            val result = Host.call("deferredSchedule", "", encodeDeferredTasks(plan), enqueueWith = { enqueue ->
                mobileAccounts.withIdentityLock { if (agent.isCurrentAccount()) enqueue() }
            })
            if (result != "ok" && agent.isCurrentAccount()) Host.notify("系统未能更新后台提醒计划")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            if (agent.isCurrentAccount()) Host.notify("系统未能更新后台提醒计划")
        }
    }
}

internal suspend fun collectCampusWork(id: Int): String = withContext(Dispatchers.IO) {
    CampusReminderWork().dispatch(
        id, attach = coroutineContext[DeferredReceipt]?.attach,
        cache = { owner, current ->
            val files = PrivateScheduleStorage(owner, current).also { it.reloadExternal() }
            KeyValueScheduleCacheStore(FileStore(), timetable = files)
        },
        holidays = { HolidayCalendar { null }.peekCached(it) },
        timetable = { owner, enabled ->
            withReminderSession(owner, enabled) { session ->
                val source = session.reminderTimetable()
                ScheduleReminder.read(source) { term -> session.readReminderSchedule(owner, source, term) }
            }
        },
        learning = { owner, enabled, read ->
            withReminderSession(owner, enabled) { session ->
                read(session::reminderLmsTodos, session::reminderLmsNotifications, session::reminderCompletedHomework)
            }
        },
        grades = { owner, enabled -> withReminderSession(owner, enabled) { it.reminderGrades() } },
        balance = { owner, enabled -> withReminderSession(owner, enabled) { it.reminderBalance() } },
        quietUntil = { owner, message ->
            val important = message.tag == ReminderMessage.EXAM || message.tag == ReminderMessage.EXAM_CHANGE
            val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
            AutoQuietPolicy.combineBulletinDeadlines(
                nowMs,
                important,
                runCatching { quietForBulletin(owner, important) }.getOrNull(),
                com.xjtu.toolbox.plugin.PluginQuietRequests.focusUntilMs(nowMs),
            )
        },
    )
}
