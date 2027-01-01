package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.ServedSchedule
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

/** null 表示该项取数失败，不能当成停课或撤销考试。 */
data class ScheduleReminderReading(
    val term: String,
    val schedule: ServedSchedule?,
    val exams: List<ExamItem>?,
)

class ScheduleReminder(
    private val state: ReminderState = ReminderState(),
    private val clock: () -> Instant = { Clock.System.now() },
) {
    companion object {
        private const val TAG = "ScheduleReminder"

        private suspend fun <T> optional(label: String, fetch: suspend () -> T): T? = try {
            fetch().also { currentCoroutineContext().ensureActive() }
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure) throw e
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "$label fetch failed")
            null
        }

        /** 后台会话只读完两张表，释放会话后由宿主重新核对归属，再发布。 */
        suspend fun read(
            source: JwxtScheduleSource,
            schedule: suspend (String) -> ServedSchedule,
        ): ScheduleReminderReading {
            val term = source.currentTerm()
            require(term.isNotBlank())
            val courses = optionalReminderRead("schedule") { schedule(term) }
            val exams = optionalReminderRead("exams") { source.examSchedule(term) }
            return ScheduleReminderReading(term, courses, exams)
        }
    }

    /** 异步通知宿主拿到待发送列表，按系统回执调用 [delivered] 或 [undelivered]。 */
    suspend fun check(
        reading: ScheduleReminderReading,
        owner: String,
        cache: ScheduleCacheStore,
        current: () -> Boolean,
        holidays: () -> Map<LocalDate, String> = { emptyMap() },
        scheduleChanged: () -> Unit = {},
        examsChanged: () -> Unit = {},
        planExams: (List<ExamItem>) -> Boolean = { false },
    ): List<ReminderMessage> {
        if (owner.isBlank() || reading.term.isBlank() || !current() || !state.isEnabled(ReminderKind.SCHEDULE)) {
            return emptyList()
        }
        val messages = mutableListOf<ReminderMessage>()
        runChecks(
            reading.term, owner, { cache }, current, holidays,
            schedule = { reading.schedule }, exams = { reading.exams },
            publish = { if (current()) it() }, send = { messages += it },
            scheduleChanged = scheduleChanged, examsChanged = examsChanged,
            retryScheduleFailure = false, planExams = planExams,
        )
        return if (current()) messages else emptyList()
    }

    fun delivered(message: ReminderMessage) {
        if (message.tag == ReminderMessage.EXAM && message.key != message.tag) {
            state.markExamDelivered(message.key)
        }
    }

    fun undelivered(message: ReminderMessage, owner: String?) {
        if (message.tag != ReminderMessage.SCHEDULE) return
        val prefs = scheduleDiffStore(owner)
        prefs.withFreshSnapshot { ScheduleDiff.setPending(prefs, message.text) }
    }

    /** 同步投递端按原顺序边取边发。课表异常留到考试检查结束后再交给原调度器。 */
    internal suspend fun runChecks(
        term: String,
        account: String?,
        cache: () -> ScheduleCacheStore,
        current: () -> Boolean,
        holidays: () -> Map<LocalDate, String>,
        schedule: suspend () -> ServedSchedule?,
        exams: suspend () -> List<ExamItem>?,
        publish: (() -> Unit) -> Unit,
        send: (ReminderMessage) -> Unit,
        scheduleChanged: () -> Unit,
        examsChanged: () -> Unit,
        retryScheduleFailure: Boolean,
        /** 到点提醒的端收下考试表、返回 true，这里就不再发临考提醒。 */
        planExams: (List<ExamItem>) -> Boolean = { false },
    ) {
        currentCoroutineContext().ensureActive()
        if (!current()) return
        val scheduleError = try {
            val served = schedule()
            currentCoroutineContext().ensureActive()
            if (served != null && served.courses.isNotEmpty() && current()) {
                val store = cache()
                ScheduleCache.courseWriteMutex.withLock {
                    if (current() && term == ScheduleCache.readCurrentTerm(store) &&
                        ScheduleCache.readRawCourses(store, term, Long.MAX_VALUE) != served.courses) {
                        ScheduleCache.storeFreshCourses(store, term, served.courses, holidays())
                    }
                }
                publish {
                    if (!current()) return@publish
                    val prefs = scheduleDiffStore(account)
                    val changes = ScheduleDiff.diffAndStore(
                        prefs, term, served.courses, served.sourceKey, clock().toEpochMilliseconds(),
                    )
                    val summary = ScheduleDiff.summarize(changes) ?: return@publish
                    val lines = changes.map { it.line() }
                    InboxStore.post(OwnInbox.scheduleChange(lines.joinToString("\n")), account)
                    send(ReminderMessage(ReminderMessage.SCHEDULE, DataStrings.current.scheduleReminderChangedTitle, summary, AppRoute.Schedule, lines = lines, recipient = account))
                    scheduleChanged()
                }
            }
            null
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure) throw e
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Schedule check failed; proceeding with exam check")
            e
        }
        if (!current()) return
        ExamChangeTracker().check(
            account = account,
            term = term,
            isCurrent = current,
            publishIfCurrent = publish,
            now = { clock().toLocalDateTime(CampusTimeZone) },
            fetch = { optional("exams", exams) },
            post = { InboxStore.postDurably(OwnInbox.examChange(it.id, it.lines.joinToString("\n"), clock()), account) },
            deliver = {
                send(ReminderMessage(
                    ReminderMessage.EXAM_CHANGE, DataStrings.current.examChangeTitle, it.lines.first(), AppRoute.Schedule, lines = it.lines,
                ))
            },
            onExams = { items ->
                val store = cache()
                val cached = ScheduleCache.readExams(store, term)
                if (cached != items && (items.isNotEmpty() || cached == null)) {
                    ScheduleCache.writeExams(store, term, items)
                    examsChanged()
                }
                val at = clock()
                val now = at.toLocalDateTime(CampusTimeZone)
                val seen = state.seenExams(account)
                val due = if (planExams(items)) emptyList<ExamCountdown.Next>() else ReminderRules.dueExams(items, now) { it in seen }
                if (due.isNotEmpty()) {
                    val receipt = state.pendingExamKey(account, due.map { ReminderRules.examId(it.exam) })
                    // 新到期的才发，但正文写全这几天没考的：同一个通知位，只写新的会把之前提醒过、还没考的那场顶掉
                    val pending = ReminderRules.dueExams(items, now) { false }.map { it.exam }
                    val message = if (receipt != null) ExamReminderPlan.message(pending, at.toEpochMilliseconds()) else null
                    if (message != null && receipt != null) send(message.copy(key = receipt))
                }
            },
        )
        if (retryScheduleFailure && scheduleError != null) throw scheduleError
    }
}
