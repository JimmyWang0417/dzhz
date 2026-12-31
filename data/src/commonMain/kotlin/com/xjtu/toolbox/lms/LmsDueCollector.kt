package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZonedDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days

/**
 * 思源作业与测试的截止，以学校的待办（`/api/todos`）为准：一次请求拿到所有没交的作业、测试和截止，
 * 不再逐门课拉活动、逐条查交没交。写进 [LmsDueStore]，待办、日程「接下来」、截止提醒都读它。
 *
 * Android 的截止提醒 Worker 与首页刷新直接调 [collect]；桌面和 serve 没有后台排程，读缓存前调 [refreshIfStale]。
 */
object LmsDueCollector {
    private const val TAG = "LmsDue"

    /** 交过或已截止的旧记录留多久（周报要看最近一周截止的作业）。 */
    private val HISTORY_KEEP: Duration = 30.days

    private var refresh = LmsDueRefresh()

    /**
     * 拉一次学校待办并落盘，返回其中的作业（不含测试）。
     *
     * 待办只列没交的：之前记过、这次不在了、截止还没到的就是交了，标成已交；截止已过的不在待办里很正常，原样留着
     * （[HISTORY_KEEP] 之后清掉）。[isCurrent] 仍为真才落盘（拉取途中切了账号就作废）。待办拉不到时抛出，旧记录不动。
     */
    suspend fun collect(
        api: LmsApi,
        account: String,
        publish: (() -> Unit) -> Unit = { it() },
        notifications: List<LmsNotification> = emptyList(),
        completedHomework: suspend (List<LmsDue>) -> Set<LmsDue> = { emptySet() },
        isCurrent: () -> Boolean,
    ): List<LmsDue> {
        if (!isCurrent()) return emptyList()
        // 请求发出后详情可能已经确认提交，晚到的旧待办不能把它重新置为未交。
        val now = Instant.now()
        val todos = api.getTodos()
        val items = merge(todos, LmsDueStore.load(account), now, notifications)
        Log.d(TAG, "LMS todos: ${todos.size} fetched, ${items.size} merged")
        if (!isCurrent()) return emptyList()
        val completed = completedHomework(items)
        return publishHomework(items, account, publish, completed, isCurrent)
    }

    // 同步发布期间其他采集可能已写入更正，提醒和已读标识必须使用锁内合并后的截止。
    internal fun publishHomework(
        items: List<LmsDue>,
        account: String,
        publish: (() -> Unit) -> Unit,
        completed: Set<LmsDue> = emptySet(),
        isCurrent: () -> Boolean,
    ): List<LmsDue> {
        var saved = emptyList<LmsDue>()
        publish { if (isCurrent()) saved = LmsDueStore.save(items, account) }
        // 只采信本轮核实的完整记录。并发刷新带回的更新待交记录（包括退回重交）优先。
        return saved.filter { !it.exam && it !in completed }
    }

    private data class NotificationDeadline(val timestamp: Long, val deadline: Instant)

    /**
     * 学校待办与盘上旧记录合并。身份与 [LmsDueStore] 一致：（课、编号、是否测试），同一门课里作业和测试可以同号。
     *
     * 在待办里的一律算没交。学校待办给出的有效截止优先，通知只能补缺或修正更早的通知。
     * 不在待办里的旧记录：截止没到就是交了；截止已过的原样留着，[HISTORY_KEEP] 之后清掉。
     */
    internal fun merge(
        todos: List<LmsTodo>,
        stored: List<LmsDue>,
        now: Instant,
        notifications: List<LmsNotification> = emptyList(),
    ): List<LmsDue> {
        // 只补学校待办缺失的截止。通知本身不能证明作业仍待交，也不能覆盖待办给出的有效截止。
        val deadlines = notifications.asSequence()
            .filter { it.courseId > 0 && (it.activityId ?: 0) > 0 && LmsNotificationGroups.of(it.type) == LmsNotificationGroups.HOMEWORK }
            .sortedBy { it.timestamp }
            .mapNotNull { n ->
                val deadline = parseDeadline(n.deadline) ?: return@mapNotNull null
                (n.courseId to n.activityId) to NotificationDeadline(n.timestamp, deadline)
            }.toMap() // 先按通知时间取最后一次有效观察，再检查是否已截止，避免旧的未来时间复活。
        val fetchedAt = now.toEpochMilli()
        val storedByKey = stored.associateBy { it.key }
        val pending = todos.filter { it.type == HOMEWORK || it.type == EXAM }.map { t ->
            val exam = t.type == EXAM
            val old = storedByKey[Triple(t.courseId, t.id, exam)]
            val oldTimestamp = old?.deadlineNotificationAt
            // 没有来源标记的旧版缓存沿用原优先级，不能凭猜测把真实截止降级成通知。
            val observed = parseDeadline(t.endTime)?.toString()
            val retainedAt = if (observed == null) old?.confirmedAt else null
            val confirmed = observed ?: old?.deadline?.takeIf { retainedAt != null }
            val update = deadlines[t.courseId to t.id]?.takeIf {
                !exam && confirmed == null && (oldTimestamp == null || it.timestamp > oldTimestamp)
            }
            val deadline = when {
                confirmed != null -> confirmed
                // 更新说已经截止时清掉旧的未来时间，仍保留消息时间，防止下一轮旧通知复活。
                update != null -> update.deadline.takeIf { it.isAfter(now) }?.toString() ?: t.endTime.orEmpty()
                else -> old?.deadline ?: t.endTime.orEmpty()
            }
            LmsDue(
                courseId = t.courseId, courseName = t.courseName, activityId = t.id, title = t.title,
                deadline = deadline,
                deadlineConfirmedAt = retainedAt,
                deadlineNotificationAt = if (confirmed != null) null else update?.timestamp ?: oldTimestamp,
                fetchedAt = fetchedAt, exam = exam,
            )
        }
        val pendingKeys = pending.mapTo(HashSet()) { it.key }
        val keepAfter = now.minusMillis(HISTORY_KEEP.inWholeMilliseconds)
        val history = stored.filter { it.key !in pendingKeys }.mapNotNull { d ->
            when {
                !isPast(d, now) -> d.copy(submitted = true, fetchedAt = fetchedAt, deadlineConfirmedAt = d.confirmedAt)
                runCatching { Instant.parse(d.deadline) }.getOrNull()?.isBefore(keepAfter) == true -> null
                else -> d
            }
        }
        return pending + history
    }

    /** 距上次采集超过 [ttl] 才跑一轮，返回这次是否真的跑了，规则见 [LmsDueRefresh]。 */
    suspend fun refreshIfStale(
        account: String,
        site: suspend () -> SiteSession,
        ttl: Duration = LmsDueRefresh.TTL,
        isCurrent: () -> Boolean = { true },
    ): Boolean = refresh.ifStale(account, ttl) { collect(LmsApi(site()), account, isCurrent = isCurrent) }

    /** 测试用：清掉节流记录。 */
    internal fun resetRefreshClock() {
        refresh = LmsDueRefresh()
    }

    internal fun parseDeadline(raw: String?) = raw?.let { runCatching { ZonedDateTime.parse(it).toInstant() }.getOrNull() }

    /** 截止已过（解析不了不算过）。 */
    internal fun isPast(d: LmsDue, now: Instant) =
        runCatching { Instant.parse(d.deadline) }.getOrNull()?.isAfter(now) == false

    /**
     * 本机还记着没交的作业或测试时，再问一次学校。在电脑或学堂网页上交的，不问就不知道。离上次查不到 [ttl] 就不查。
     *
     * 返回待交里有没有新布置的，或改了标题、截止的：首页「思源」卡片显示的是这些，要跟着重取。
     * 只是交掉了几份不算，那张卡不写交没交。
     */
    suspend fun requeryPending(
        account: String,
        site: suspend () -> SiteSession,
        ttl: Duration = LmsDueRefresh.TTL,
        isCurrent: () -> Boolean,
    ): Boolean {
        val before = pending(account)
        return before.isNotEmpty() && refreshIfStale(account, site, ttl, isCurrent) && !before.containsAll(pending(account))
    }

    /** 用户在待办页下拉：不看间隔马上查，允许登录。返回值同 [requeryPending]。 */
    suspend fun requeryForUser(account: String, manager: SessionManager): Boolean {
        val epoch = AccountContext.switchEpoch
        return withContext(Dispatchers.IO) {
            requeryPending(
                account,
                site = { manager.ensureSite(LoginType.LMS, userInitiated = true) },
                ttl = Duration.ZERO,
                isCurrent = { AccountContext.activeAccountId == account && AccountContext.switchEpoch == epoch },
            )
        }
    }

    private fun pending(account: String): Set<Triple<Any, String, String>> {
        val now = Instant.now()
        return LmsDueStore.load(account).filter { !it.submitted && !isPast(it, now) }
            .mapTo(HashSet()) { Triple(it.key, it.title, it.deadline) }
    }

    /** 学校待办里的类型串（新站 `LearningActivityEnum`）。 */
    private const val HOMEWORK = "homework"
    private const val EXAM = "exam"
}

/**
 * 选出"最新学期"的全部课程。
 *
 * 认不出学期的课（`academic_year` / `semester` 为 null）不参与，也不会被当成最新；
 * 一门都认不出时退化成不筛——宁可多查几门，也别让待办空着。
 */
fun newestTermCourses(courses: List<LmsCourseSummary>): List<LmsCourseSummary> {
    fun order(c: LmsCourseSummary) = lmsTermOrder(c.semester.code, c.academicYear.code)
    val newest = courses.mapNotNull(::order).maxOrNull() ?: return courses
    return courses.filter { order(it) == newest }
}

/**
 * 思源学期排序键：`2026-1` → `202601`，越大越新；认不出返回 null。
 *
 * 为什么不用 `academicYear.sort` + `semester.sort`：实测 `academic_year.sort` 恒为 0
 * （字段在，值不区分学年），退化后只剩 `semester.sort`，而它的顺序是**越旧越大**
 * （2025-1=5 > 2025-2=4 > 2026-1=1），于是"最新学期"恰好选中一年前那个。
 * `semester.name` / `real_name` 实测全是 null，`code` 是唯一单调可比的锚点。
 */
fun lmsTermOrder(semesterCode: String?, academicYearCode: String?): Int? {
    val year = semesterCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: academicYearCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: return null
    val term = semesterCode?.substringAfter('-', "")?.trim()?.toIntOrNull() ?: 0
    return year * 100 + term
}

private val LmsDue.key get() = Triple(courseId, activityId, exam)
