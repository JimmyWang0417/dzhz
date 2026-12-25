@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.AttendanceOwner
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.attendance.attendanceSite
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.withReminderSession
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.notification.ReminderState
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.schedule.HolidayCalendar
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.PrivateScheduleStorage
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.widget.ScheduleCards
import com.xjtu.toolbox.widget.smart.SwipeReminderRules
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Block
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Verdict
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.time.Clock
import kotlin.uuid.Uuid

private val swipeKind = ReminderKind.SWIPE
private val swipeReconcileLock = Mutex()
private val latestSwipeSerial = MutableStateFlow("")

private fun swipeNowMs(): Long = Clock.System.now().toEpochMilliseconds()
private fun swipeRevision(): String = Uuid.random().toString()
private val LocalDateTime.minuteOfDay: Int get() = hour * 60 + minute

private fun isDone(state: ReminderState, owner: String, block: Block): Boolean =
    state.hasSeen(swipeKind, SwipeReminderWork.seenKey(owner, block))

private fun isTried(state: ReminderState, owner: String, block: Block): Boolean =
    state.hasSeen(swipeKind, SwipeReminderWork.triedKey(owner, block))

private fun markDone(state: ReminderState, owner: String, block: Block) {
    state.markSeen(swipeKind, listOf(SwipeReminderWork.seenKey(owner, block)))
}

private fun markTried(state: ReminderState, owner: String, block: Block) {
    state.markSeen(swipeKind, listOf(SwipeReminderWork.triedKey(owner, block)))
}

private suspend fun loadSwipePlan(
    owner: String,
    now: LocalDateTime,
    current: () -> Boolean,
): Pair<List<Block>, KeyValueScheduleCacheStore>? {
    val files = PrivateScheduleStorage(owner, current).also { it.reloadExternal() }
    val cache = KeyValueScheduleCacheStore(FileStore(), timetable = files)
    val agenda = TermAgenda.load(cache, files.customCourses, owner, rememberCourseNames = false) ?: return null
    val exams = ScheduleCache.readExams(cache, agenda.termCode).orEmpty()
    val widgetExams = ScheduleCards.examsToWidgetCourses(exams, now.date, now)
    return SwipeReminderRules.blocksOn(agenda, now.date, widgetExams) to cache
}

/** Cancels any active swipe reminder notice on logout or account switch. */
internal fun cancelSwipeNotice() {
    Host.post("scheduleNoticeCancel", SwipeReminderWork.NOTICE_ID.toString())
}

/** Removes persisted swipe reminder cursors for [account] during account deletion. */
internal fun clearSwipeReminderAccount(account: String) {
    val state = ReminderState()
    val gone = state.seen(swipeKind).filter { SwipeReminderWork.belongsToAccount(it, account) }
    state.forget(swipeKind, gone)
}

/**
 * Reconciles the HarmonyOS one-shot WorkScheduler task for #1231 swipe reminders.
 * Fail-closed: disables both alternating work IDs and cancels notice 3105 when disabled,
 * demo/unauthenticated, lacking notification permission, or after account switch.
 */
internal suspend fun reconcileSwipeReminders(
    owner: String?,
    current: () -> Boolean,
    targetWorkId: Int = SwipeReminderWork.WORK_ID,
) = swipeReconcileLock.withLock {
    val serial = swipeRevision()
    latestSwipeSerial.value = serial
    fun valid() = latestSwipeSerial.value == serial && current()

    val (activeOwner, enabled) = mobileAccounts.withIdentityLock {
        if (!valid()) return@withIdentityLock null
        val active = mobileAccounts.state.value.active
        val eligible = SwipeReminderWork.isEligibleAccount(owner) &&
            active != null &&
            active.accountId == owner
        val state = ReminderState()
        (owner.takeIf { eligible }) to (eligible && state.isEnabled(swipeKind))
    } ?: return@withLock

    val canPost = if (enabled) {
        try {
            Host.call("textNoticeStatus", "") == "enabled"
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    } else false

    if (!valid()) return@withLock

    val payload = withContext(Dispatchers.IO) {
        if (activeOwner == null || !enabled || !canPost) {
            SwipeReminderWork.encodeForegroundPlan(targetId = null, delayMs = 0L, revision = null)
        } else {
            val now = nowOnCampus()
            val state = ReminderState()
            val blocks = loadSwipePlan(activeOwner, now, ::valid)?.first.orEmpty()
            val targetAt = SwipeReminderWork.nextAskAtMs(
                today = now.date,
                nowMinute = now.minuteOfDay,
                blocks = blocks,
                isDone = { isDone(state, activeOwner, it) },
                isTried = { isTried(state, activeOwner, it) },
            )
            val delay = SwipeReminderWork.delayMs(targetAt, swipeNowMs(), minDelayMs = 0L)
            SwipeReminderWork.encodeForegroundPlan(
                targetId = targetWorkId.takeIf { it in SwipeReminderWork.WORK_IDS } ?: SwipeReminderWork.WORK_ID,
                delayMs = delay,
                revision = swipeRevision(),
            )
        }
    }

    if (!valid()) return@withLock
    val cancel = activeOwner == null || !enabled || !canPost
    val result = try {
        withTimeoutOrNull(15_000L) {
            Host.call(
                "deferredSchedule",
                "",
                payload,
                enqueueWith = { enqueue ->
                    mobileAccounts.withIdentityLock {
                        if (valid()) {
                            if (cancel) cancelSwipeNotice()
                            enqueue()
                        }
                    }
                },
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    if (result != "ok" && result != "unsupported" && valid()) {
        Host.notify("系统未能更新刷卡提醒计划")
    }
}

/** DeferredWork entry map to merge into `NoticeDelivery.deferredHandlers`. */
internal val swipeDeferredHandlers: Map<Int, suspend (Int) -> String> =
    SwipeReminderWork.WORK_IDS.associateWith { ::collectSwipeWork }

/**
 * Runs inside the isolated HarmonyOS DeferredWork process. Never references `mobileAccounts`.
 * Queries attendance strictly through `withReminderSession` with account-switch rechecks.
 */
internal suspend fun collectSwipeWork(id: Int): String = withContext(Dispatchers.IO) {
    if (id !in SwipeReminderWork.WORK_IDS) return@withContext ""
    val state = ReminderState()
    if (!state.isEnabled(swipeKind)) return@withContext ""
    val accounts = AccountStore()
    val account = accounts.activeAccount() ?: return@withContext ""
    val owner = account.accountId.takeIf(SwipeReminderWork::isEligibleAccount) ?: return@withContext ""
    val stamp = account.lastUsedAt
    fun owns(): Boolean = state.isEnabled(swipeKind) &&
        accounts.activeAccount()?.let { it.accountId == owner && it.lastUsedAt == stamp } == true

    val now = nowOnCampus()
    val (blocks, cache) = loadSwipePlan(owner, now, ::owns) ?: return@withContext ""
    if (!owns()) return@withContext ""

    val due = SwipeReminderWork.dueBlock(
        blocks = blocks,
        nowMinute = now.minuteOfDay,
        isDone = { isDone(state, owner, it) },
        isTried = { isTried(state, owner, it) },
    )

    var remindBlock: Block? = null
    if (due != null) {
        val verdict = checkSwipeBlock(
            owner = owner,
            postgraduate = account.accountType == AccountType.POSTGRADUATE,
            block = due,
            cache = cache,
            owns = ::owns,
        )
        if (!owns()) return@withContext ""
        when {
            verdict == Verdict.UNKNOWN && !isTried(state, owner, due) -> markTried(state, owner, due)
            verdict == Verdict.REMIND && SwipeReminderWork.stillWanted(
                block = due,
                now = nowOnCampus(),
                expectedAccount = owner,
                activeAccount = accounts.activeAccountId(),
                enabled = state.isEnabled(swipeKind),
            ) -> remindBlock = due
            else -> markDone(state, owner, due)
        }
    }

    if (!owns()) return@withContext ""

    var settled = false
    coroutineContext[DeferredReceipt]?.attach?.invoke { index, outcome ->
        when {
            index != 0 || !owns() -> false
            outcome == null -> !settled
            settled -> false
            else -> {
                settled = true
                if (outcome) {
                    remindBlock?.let { markDone(state, owner, it) }
                }
                true
            }
        }
    }

    val after = nowOnCampus()
    val nextAt = SwipeReminderWork.nextAskAtMs(
        today = after.date,
        nowMinute = after.minuteOfDay,
        blocks = blocks,
        isDone = { it.id == remindBlock?.id || isDone(state, owner, it) },
        isTried = { isTried(state, owner, it) },
    )
    val successorId = SwipeReminderWork.nextWorkId(id)
    val delay = SwipeReminderWork.delayMs(nextAt, swipeNowMs(), minDelayMs = SwipeReminderWork.MIN_WORKER_RETRY_DELAY_MS)
    val schedule = SwipeReminderWork.encodeSuccessorPlan(successorId, delay, swipeRevision())

    buildJsonObject {
        put("schedule", schedule)
        remindBlock?.let { block ->
            val (title, text) = SwipeReminderRules.text(block)
            val clickUri = XjtuDeepLink.linkFor(AppRoute.Attendance)
                ?: checkNotNull(XjtuDeepLink.linkFor(AppRoute.Schedule))
            putJsonArray("notices") {
                addJsonObject {
                    put("id", SwipeReminderWork.NOTICE_ID)
                    putJsonObject("body") {
                        put("title", title)
                        put("detail", text)
                        put("expandedText", text)
                        put("clickUri", clickUri)
                    }
                }
            }
        }
    }.toString()
}

private suspend fun checkSwipeBlock(
    owner: String,
    postgraduate: Boolean,
    block: Block,
    cache: KeyValueScheduleCacheStore,
    owns: () -> Boolean,
): Verdict {
    val cachedSwipe = runCatching {
        AttendanceRecordStore.swipeForWidget(AttendanceOwner(owner, postgraduate), swipeNowMs())?.swipe()
    }.getOrNull()
    if (SwipeReminderWork.shouldSkipFromCachedSwipe(cachedSwipe?.minuteOfDay, block)) {
        return Verdict.SWIPED
    }
    val today = LocalDate.parse(block.date)
    // Fail closed if holiday cache is absent or stale for the current year.
    val holidays = HolidayCalendar { null }.peekCached(cache)
    if (!SwipeReminderRules.coversYear(holidays.keys, today)) return Verdict.UNKNOWN
    if (today in holidays) return Verdict.NOT_TRACKED

    return try {
        withReminderSession(owner, owns) { session ->
            val api = AttendanceApi(attendanceSite(session, interactive = false))
            val todayStreams = api.getStreams(block.date, block.date)
            if (!owns()) return@withReminderSession Verdict.UNKNOWN
            val first = SwipeReminderRules.judge(block, nowOnCampus().minuteOfDay, todayStreams, records = null)
            if (first == Verdict.SWIPED || first == Verdict.TOO_LATE) return@withReminderSession first

            val since = today.minus(SwipeReminderRules.EVIDENCE_DAYS, DateTimeUnit.DAY).toString()
            val records = api.getWaterRecords(startDate = since, endDate = block.date)
            val streams = api.getStreams(since, block.date)
            if (!owns()) return@withReminderSession Verdict.UNKNOWN
            SwipeReminderRules.judge(block, nowOnCampus().minuteOfDay, streams, records)
        } ?: Verdict.UNKNOWN
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        Verdict.UNKNOWN
    }
}
