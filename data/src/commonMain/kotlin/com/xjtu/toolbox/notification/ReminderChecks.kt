package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.dailySpendRate
import com.xjtu.toolbox.card.runwayDays
import com.xjtu.toolbox.community.CommunityActivityKind
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.community.communityDelta
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.NewGradeCursor
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LMS_MESSAGE_PAGE_SIZE
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.lms.remaining
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.schedule.ExamCountdown
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.HolidayApi
import kotlinx.coroutines.sync.withLock
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** 一条要送到系统通知的提醒。[tag] 区分是哪一类，[key] 相同的后来者覆盖先来者。 */
data class ReminderMessage(
    val tag: String,
    val title: String,
    val text: String,
    val route: AppRoute,
    val lines: List<String> = emptyList(),
    val key: String = tag,
    /** 采集开始时的账号，不能等用户点击通知再取。 */
    val recipient: String? = null,
) {
    companion object {
        const val SCHEDULE = "schedule"
        const val EXAM = "exam"
        const val EXAM_CHANGE = "exam_change"
        const val LMS = "lms"
        const val LMS_MESSAGE = "lms_message"
        const val GRADE = "grade"
        const val CAMPUS_CARD = "campus_card"
        const val NOTICE = "notice"
        const val TODO = "todo"
        const val TERM_REPORT = "term_report"
        const val YEAR_REPORT = "year_report"
    }
}

/** 各端接进共享检查的口：取会话、送达、缓存。 */
interface ReminderHost {
    /** 当前账号（切账号后与启动时不同，检查就不再落盘）。 */
    val account: String?

    fun isCurrent(): Boolean = true

    fun publishIfCurrent(publish: () -> Unit) {
        if (isCurrent()) publish()
    }

    /** 已登录的站点；要短信验证 / 密码失效 / 没账号时为 null（直接放弃这一轮，不重试）。 */
    suspend fun site(type: LoginType): SiteSession?

    suspend fun manager(): SessionManager?

    /** 考试表缓存（课表、首页、屁岱读的同一份）。 */
    val cache: ScheduleCacheStore

    /** 送到系统通知。真的发出去才返回 true（没授权、渠道被关都是 false，调用方据此决定是否记「已提醒」）。 */
    fun deliver(message: ReminderMessage): Boolean

    /** 课表有变 / 考试表有变落盘之后：各端刷新自己的小组件、首页。 */
    fun scheduleChanged() {}

    fun examsChanged() {}
}

/** 各类提醒的判定（纯函数，单测直接喂数据）。 */
object ReminderRules {
    /** 同组多条进消息列表，单条优先直达公告或活动。 */
    fun lmsMessageRoute(items: List<LmsNotification>): AppRoute.Lms {
        val inbox = AppRoute.Lms(messages = true)
        val item = items.singleOrNull() ?: return inbox
        val course = item.courseId.takeIf { it > 0 }
        if (LmsNotificationGroups.of(item.type) == LmsNotificationGroups.BULLETIN) {
            val id = item.bulletinId?.takeIf { it > 0 } ?: return course?.let { AppRoute.Lms(it) } ?: inbox
            if (course == null && item.courseName.isNotBlank()) return inbox
            return AppRoute.Lms(course, bulletinId = id)
        }
        return if (course == null) inbox else AppRoute.Lms(course, item.activityId)
    }

    /** 作业距截止还有这么久就提醒。 */
    const val LMS_AHEAD_HOURS = 48L

    /** 考试提前几天开始提醒。与屁岱气泡的口径一致，别一个说三天一个说一周。 */
    const val EXAM_AHEAD_DAYS = 3

    /**
     * 该提醒的作业：没交、截止还没到、落进 [LMS_AHEAD_HOURS] 小时窗口、没提醒过。
     * 返回（去重 id，通知里那一行），按截止先后。已过截止的不发：那时候提醒除了添堵没有别的用。
     */
    fun lmsFresh(due: List<LmsDue>, now: Instant, seen: (String) -> Boolean): List<Pair<String, String>> {
        val horizon = now + LMS_AHEAD_HOURS.hours
        return due.asSequence()
            .filter { !it.submitted }
            .mapNotNull { d -> runCatching { Instant.parse(d.deadline) }.getOrNull()?.let { it to d } }
            .filter { (deadline, _) -> deadline >= now && deadline <= horizon }
            .sortedBy { it.first }
            .map { (deadline, d) -> "${d.courseId}-${d.activityId}-$deadline" to "[${d.courseName}] ${d.title} · ${remaining(now, deadline)}" }
            .filterNot { seen(it.first) }
            .toList()
    }

    /** 考试的去重 id：课程名 + 日期，改期算新的一场。 */
    fun examId(exam: ExamItem) = "${exam.courseName}|${exam.examDate}"

    /** 该提醒的考试：[EXAM_AHEAD_DAYS] 天内、没考完、没提醒过的都算，不只最近那一场（一天考两门时另一场也要提醒）。 */
    fun dueExams(exams: List<ExamItem>, now: LocalDateTime, seen: (id: String) -> Boolean): List<ExamCountdown.Next> =
        ExamCountdown.upcoming(exams, now).filter { it.daysLeft <= EXAM_AHEAD_DAYS && !seen(examId(it.exam)) }

    /** 一轮只发一条（考试提醒共用一个通知位，分开发会互相覆盖）；没有该提醒的返回 null。 */
    fun examMessage(due: List<ExamCountdown.Next>): ReminderMessage? {
        val first = due.firstOrNull() ?: return null
        if (due.size == 1) {
            return ReminderMessage(ReminderMessage.EXAM, "${first.exam.courseName}${first.label}", examDetail(first.exam), AppRoute.Schedule)
        }
        val lines = due.map { "${it.exam.courseName}：${examDetail(it.exam)}" }
        return ReminderMessage(ReminderMessage.EXAM, "${due.size} 场考试临近，最近一场${first.label}", lines.first(), AppRoute.Schedule, lines = lines)
    }

    fun examDetail(exam: ExamItem): String = listOfNotNull(
        exam.examDate.takeIf { it.isNotBlank() },
        exam.examTime.takeIf { it.isNotBlank() },
        exam.location.takeIf { it.isNotBlank() },
        exam.seatNumber.takeIf { it.isNotBlank() }?.let { "座位 $it" },
    ).joinToString(" · ")

    /** 校园卡低余额检查的去重键（按账号隔离，充过值回到安全线以上后清除）。 */
    fun campusCardLowKey(account: String?): String = "low:${account.orEmpty()}"

    /** 与首页 Hero Card 保持一致的低余额口径：预计可用天数 ≤ 3 天，或样本不足时余额 ≤ 30 元。 */
    const val CAMPUS_CARD_LOW_RUNWAY_DAYS = 3
    const val CAMPUS_CARD_FALLBACK_THRESHOLD = 30.0

    /** 校园卡低余额判定：处于低余额且未提醒过 → 发通知；回到安全线以上且之前提醒过 → 重置状态。 */
    enum class CampusCardDecision { NOTIFY, RESET, NONE }

    fun campusCardLow(balance: Double, runwayDays: Int?): Boolean {
        if (!balance.isFinite() || balance < 0.0) return false
        return if (runwayDays != null) runwayDays <= CAMPUS_CARD_LOW_RUNWAY_DAYS else balance <= CAMPUS_CARD_FALLBACK_THRESHOLD
    }

    fun campusCardDecision(balance: Double, runwayDays: Int?, alreadyNotified: Boolean): CampusCardDecision {
        if (!balance.isFinite() || balance < 0.0) return CampusCardDecision.NONE
        val isLow = campusCardLow(balance, runwayDays)
        return when {
            isLow && !alreadyNotified -> CampusCardDecision.NOTIFY
            !isLow && alreadyNotified -> CampusCardDecision.RESET
            else -> CampusCardDecision.NONE
        }
    }

    /** 校园卡低余额通知正文（跨平台纯 Kotlin 两位小数格式化）。 */
    fun campusCardLowBody(balance: Double, runwayDays: Int?, pendingAmount: Double = 0.0): String {
        val reason = when {
            runwayDays == null -> "已不足 ¥${formatYuan(CAMPUS_CARD_FALLBACK_THRESHOLD)}"
            runwayDays <= 2 -> "照现在的消费撑不过 3 天"
            else -> "照现在的消费约够 $runwayDays 天"
        }
        val base = "当前余额 ¥${formatYuan(balance)}，$reason，记得及时充值"
        return if (pendingAmount.isFinite() && pendingAmount >= 0.01) {
            "$base（另有待结算 ¥${formatYuan(pendingAmount)}）"
        } else {
            base
        }
    }

    private fun formatYuan(amount: Double): String {
        val cents = (amount * 100.0).roundToLong()
        val sign = if (cents < 0) "-" else ""
        val absCents = abs(cents)
        val yuan = absCents / 100
        val frac = (absCents % 100).toString().padStart(2, '0')
        return "$sign$yuan.$frac"
    }
}

/** 两项社区提醒各对应一个 [ReminderKind]，开关和去重游标都存在 [ReminderState]。 */
val CommunityActivityKind.reminder: ReminderKind
    get() = when (this) {
        CommunityActivityKind.REPLY -> ReminderKind.COMMUNITY_REPLY
        CommunityActivityKind.MENTION -> ReminderKind.COMMUNITY_MENTION
    }

/**
 * 后台提醒的检查：开关、取数、判定、去重、基线都在这里，Android 的 Worker 与桌面的计时器只管「什么时候跑」。
 *
 * 每个方法是一轮：开关关着或拿不到会话就静默返回；网络等临时故障照常抛出，由调用方退避。
 */
class ReminderChecks(
    private val host: ReminderHost,
    private val state: ReminderState = ReminderState(),
    private val clock: () -> Instant = { Clock.System.now() },
) {

    private val examChanges = ExamChangeTracker()

    /** 思源学堂作业快截止。每份作业只提醒一次：第一次落进窗口时发，发出去了才记。 */
    /** 思源：作业截止（[ReminderKind.LMS]）与学堂新消息（[ReminderKind.LMS_MESSAGE]）各听各的开关，共用一次登录。 */
    suspend fun lms() {
        val dueOn = state.isEnabled(ReminderKind.LMS)
        val messagesOn = state.isEnabled(ReminderKind.LMS_MESSAGE)
        if (!host.isCurrent() || (!dueOn && !messagesOn)) return
        val account = host.account
        // 只比账号 ID 抓不住 A→B→A：一次采集期间切走又切回来，ID 相同但中间那次请求走的是 B 的后端
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.LMS) ?: return
        val api = LmsApi(site)
        fun current() = host.isCurrent() && host.account == account && AccountContext.switchEpoch == epoch
        if (!current()) return
        val notifications = if (messagesOn) lmsMessages(api, account, ::current) else emptyList()
        if (!dueOn || !current()) return
        val due = LmsDueCollector.collect(api, account.orEmpty(), { write ->
            host.publishIfCurrent { if (current()) write() }
        }, notifications, ::current)
        // 请求期间切过账号（含切走又切回）：这批作业属于别的账号，不弹也不记游标
        if (!current()) return
        val fresh = ReminderRules.lmsFresh(due, clock()) { state.hasSeen(ReminderKind.LMS, it) }
        if (fresh.isEmpty()) return
        val lines = fresh.map { it.second }
        val message = ReminderMessage(
            tag = ReminderMessage.LMS,
            title = if (lines.size == 1) "作业快截止了" else "${lines.size} 份作业快截止了",
            text = lines.first(), route = AppRoute.Lms(), lines = lines,
        )
        host.publishIfCurrent {
            if (current() && host.deliver(message)) state.markSeen(ReminderKind.LMS, fresh.map { it.first })
        }
    }

    /**
     * 学堂的新消息（作业退回、成绩更新、讨论回复、公告……）进 App 通知：按新站分组（[LmsNotificationGroups]）
     * 每组发一条，[ReminderMessage.key] 是组名，各端据此分到各自的通知渠道；每条消息只报一次。
     * 作业截止提醒开着时，作业「快截止」不在这里重复报（测试不在截止提醒里，照常报）。拉不到就算了，不影响截止提醒。
     */
    private suspend fun lmsMessages(api: LmsApi, account: String?, current: () -> Boolean): List<LmsNotification> {
        // 只报最近两周的：第一次开这项时不把攒了很久的未读一股脑推出来
        val since = clock().toEpochMilliseconds() - MESSAGE_WINDOW_MS
        val skip = if (state.isEnabled(ReminderKind.LMS)) DUE_NOTIFICATION_TYPES else emptySet()
        val recent = try {
            recentNotifications(api, since).filter { it.timestamp >= since }
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            return emptyList()
        }
        if (!current()) return emptyList()
        val fresh = recent.filter { it.unread && it.type !in skip }
            .filter { !state.hasSeen(ReminderKind.LMS_MESSAGE, "ntf:${it.id}") }
        fresh.groupBy { LmsNotificationGroups.of(it.type) }.forEach { (group, items) ->
            val lines = items.map { n -> listOf(n.courseName, n.title).filter { it.isNotBlank() }.joinToString("：").ifBlank { group.title } }
            val message = ReminderMessage(
                tag = ReminderMessage.LMS_MESSAGE, recipient = account,
                title = if (items.size == 1) "学堂${group.title}" else "学堂${group.title} · ${items.size} 条",
                text = lines.first(), route = ReminderRules.lmsMessageRoute(items), lines = lines, key = group.key,
            )
            host.publishIfCurrent {
                if (current() && host.deliver(message)) state.markSeen(ReminderKind.LMS_MESSAGE, items.map { "ntf:${it.id}" })
            }
        }
        return recent
    }

    /**
     * 往下翻到时间窗之外或列表到底（新到旧）。按「这一页有没有新消息」判断还要不要翻，不按固定页数截断：
     * 窗口里第 N 页之后的消息照样读得到；上游万一忽略 offset、一直回同一满页，第二页没有新 ID 就停，
     * 不会一直往列表里追加重复项、拖住后面的截止提醒。[MAX_MESSAGE_PAGES] 只是最后一道保险。
     */
    private suspend fun recentNotifications(api: LmsApi, since: Long): List<LmsNotification> {
        val all = LinkedHashMap<String, LmsNotification>()
        var offset = 0
        repeat(MAX_MESSAGE_PAGES) {
            val page = api.getNotifications(offset = offset)
            offset += page.size
            val added = page.count { all.putIfAbsent(it.id, it) == null }
            if (added == 0 || page.size < LMS_MESSAGE_PAGE_SIZE || page.last().timestamp < since) return all.values.toList()
        }
        Log.w(TAG, "学堂消息翻了 $MAX_MESSAGE_PAGES 页还没到两周前，先报这些")
        return all.values.toList()
    }

    /** 课表被改、考试表被改、考试临近。 */
    suspend fun schedule() {
        if (!host.isCurrent() || !state.isEnabled(ReminderKind.SCHEDULE)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.JWXT) ?: return
        fun isCurrent() = host.isCurrent() && host.account == account && AccountContext.switchEpoch == epoch
        if (!isCurrent()) return
        val api = JwxtScheduleApi(site)
        val term = api.currentTerm()
        if (!isCurrent()) return
        // 课表和考试各查各的：课表源出错（比如备选源这轮超时）不能连带跳过考试提醒。
        // 课表的错留到考试查完再抛，任务照常重试；取消、切号这类「整轮作废」的照常立刻退出
        val scheduleError = try {
            scheduleChange(api, term, ::isCurrent)
            null
        } catch (e: CancellationException) {
            throw e // 含切号（StaleSessionOperation 也是取消）
        } catch (e: Exception) {
            Log.w(TAG, "课表检查失败，考试照常查：${e.message}")
            e
        }
        if (isCurrent()) upcomingExam(api, term, account, epoch)
        scheduleError?.let { throw it }
    }

    /**
     * [ScheduleDiff.diffAndStore] 比完就把快照推进了，所以变更只报一次。发不出通知时写 pending，
     * 让屁岱气泡接手——总不能两边都不说。
     *
     * 切换账号或演示会话后，丢弃此前请求的结果。
     */
    private suspend fun scheduleChange(api: JwxtScheduleApi, term: String, isCurrent: () -> Boolean) {
        val courses = ScheduleSourceRouter.getSchedule(jwxt = api, termCode = term, manager = host.manager(), isCurrent = isCurrent)
        if (courses.isEmpty()) return
        if (!isCurrent()) return
        // 先把新课表写进展示缓存（和日程页同一处落盘），再报变更、叫小组件重画：
        // 不写的话通知说换了教室，小组件和首页读到的还是旧课表；同一次变化又已被快照消费，不会再报
        val cache = host.cache
        if (term == ScheduleCache.readCurrentTerm(cache)) ScheduleCache.courseWriteMutex.withLock {
            if (isCurrent() && ScheduleCache.readRawCourses(cache, term, Long.MAX_VALUE) != courses) {
                ScheduleCache.storeFreshCourses(cache, term, courses, HolidayApi.peekCached(cache))
            }
        }
        host.publishIfCurrent {
            if (!isCurrent()) return@publishIfCurrent
            val diff = ScheduleDiff.diffAndStore(scheduleDiffStore(), term, courses, ScheduleSourceRouter.servedSource().key)
            val summary = ScheduleDiff.summarize(diff) ?: return@publishIfCurrent
            InboxStore.post(OwnInbox.scheduleChange(summary))
            val message = ReminderMessage(ReminderMessage.SCHEDULE, "课表有变动", summary, AppRoute.Schedule)
            if (!host.deliver(message)) ScheduleDiff.setPending(scheduleDiffStore(), summary)
            host.scheduleChanged()
        }
    }

    private suspend fun upcomingExam(api: JwxtScheduleApi, term: String, account: String?, epoch: Long) {
        examChanges.check(
            account = account,
            term = term,
            isCurrent = { host.isCurrent() && host.account == account && AccountContext.switchEpoch == epoch },
            publishIfCurrent = host::publishIfCurrent,
            now = { clock().toLocalDateTime(CampusTimeZone) },
            fetch = {
                try {
                    if (host.isCurrent()) api.examSchedule(term) else null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "考试表拉取失败：${e.message}")
                    null
                }
            },
            post = { InboxStore.postDurably(OwnInbox.examChange(it.id, it.lines.joinToString("\n"), clock()), account) },
            deliver = {
                host.deliver(ReminderMessage(
                    ReminderMessage.EXAM_CHANGE, "考试安排有变", it.lines.first(), AppRoute.Schedule, lines = it.lines,
                ))
            },
            onExams = { exams ->
                val cache = host.cache
                val cached = ScheduleCache.readExams(cache, term)
                // 空响应可初始化空缓存，有历史考试时保留已有展示数据。
                if (cached != exams && (exams.isNotEmpty() || cached == null)) {
                    ScheduleCache.writeExams(cache, term, exams)
                    host.examsChanged()
                }
                remindUpcomingExam(exams)
            },
        )
    }

    private fun remindUpcomingExam(exams: List<ExamItem>) {
        val now = clock().toLocalDateTime(CampusTimeZone)
        val due = ReminderRules.dueExams(exams, now) { state.hasSeen(ReminderKind.SCHEDULE, it) }
        if (due.isEmpty()) return
        // 新到期的才发，但正文写全这几天没考的：同一个通知位，只写新的会把之前提醒过、还没考的那场顶掉
        val message = ReminderRules.examMessage(ReminderRules.dueExams(exams, now) { false }) ?: return
        if (host.deliver(message)) state.markSeen(ReminderKind.SCHEDULE, due.map { ReminderRules.examId(it.exam) }.distinct())
    }

    /** 新成绩（#428）。游标与首页共用（[GradeCursorStore]），通知发不出去退回「待提醒」计数让屁岱接手。 */
    suspend fun grade() {
        if (!host.isCurrent() || !state.isEnabled(ReminderKind.GRADE)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.JWAPP) ?: return
        val terms = JwappApi(site).getGrade()
        host.publishIfCurrent {
            // 请求期间切了账号：旧账号的成绩不推进新账号的游标、不进新账号的收纳
            if (host.account != account || AccountContext.switchEpoch != epoch) return@publishIfCurrent
            val total = terms.sumOf { it.scoreList.size }
            // 空表多半是教务抽风，不拿它推进游标
            if (total == 0) return@publishIfCurrent
            // 学期总结在成绩出齐时提醒：记下各学期哪些课已出分（只记出没出，不存分数）
            com.xjtu.toolbox.termreport.TermReportGrades.recordGraded(terms, account)
            val fresh = GradeCursorStore.advance(terms, account)
            if (fresh.isEmpty()) return@publishIfCurrent
            InboxStore.post(OwnInbox.grade(fresh.size, total, fresh.map { NewGradeCursor.displayName(it.courseName) }), account)
            // 只写课名和门数，不写分数：通知在锁屏上也看得见
            val delivered = host.deliver(ReminderMessage(ReminderMessage.GRADE, "出新成绩了", NewGradeCursor.summary(fresh), AppRoute.JwappScore))
            if (!delivered) GradeCursorStore.setPending(GradeCursorStore.pending(account) + fresh.size, account)
        }
        termReportReady(account, epoch)
        yearReportReady(account, epoch)
    }

    /**
     * 年度总结的提醒单独一个入口：只读本机、不联网，不依赖成绩提醒开没开
     * （Android 上由一个定在 12 月 26 日的一次性任务调，查成绩那一轮也会顺带看一眼）。
     */
    suspend fun yearReport() {
        if (!host.isCurrent()) return
        yearReportReady(host.account, AccountContext.switchEpoch)
    }

    /**
     * 学期总结的提醒：学期结束后第一轮提醒「好了」，之后成绩出齐再提醒一次「出齐了」（见 TermReportGrades）。
     * 判断「出齐」要知道哪些课是 1 学分及以下的：学分顺手用教务会话补查。
     */
    private suspend fun termReportReady(account: String?, epoch: Long) {
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        val reminder = runCatching {
            val source = host.site(LoginType.JWXT)?.let { com.xjtu.toolbox.schedule.JwxtScheduleApi(it) }
            com.xjtu.toolbox.termreport.TermReportGrades.notificationAfterGrades(host.cache, account, source)
        }.getOrNull() ?: return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch &&
                host.deliver(ReminderMessage(ReminderMessage.TERM_REPORT, reminder.title, reminder.text, AppRoute.TermReport))
            ) reminder.commit()
        }
    }

    /** 年度总结：北京时间 12 月 26 日起提醒一次（见 YearReportReminder）。 */
    private suspend fun yearReportReady(account: String?, epoch: Long) {
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        val reminder = runCatching { com.xjtu.toolbox.termreport.YearReportReminder.notificationIfDue(account) }.getOrNull() ?: return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch &&
                host.deliver(ReminderMessage(ReminderMessage.YEAR_REPORT, reminder.title, reminder.text, AppRoute.TermReport))
            ) reminder.commit()
        }
    }

    /** 校园卡余额低提醒（#606，与首页 Hero Card 同口径）。充回安全线以上后自动重置，下次跌破再提醒。 */
    suspend fun campusCard() {
        if (!state.isEnabled(ReminderKind.CAMPUS_CARD)) return
        val account = host.account
        val epoch = AccountContext.switchEpoch
        val site = host.site(LoginType.CAMPUS_CARD) ?: return
        val api = CampusCardApi(site)
        val info = api.getCardInfo()
        if (!host.isCurrent() || host.account != account || AccountContext.switchEpoch != epoch) return
        // 流水没拉到就跳过这一轮：吞成空表的话日均算不出，口径从「够几天」翻到「≤30 元」，
        // 会把「已提醒」清掉、下一轮又提醒一次（#1027）。取消照常往上抛
        val recentTx = try {
            api.getTransactions(page = 1, pageSize = 50).second
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return
        }
        if (host.account != account || AccountContext.switchEpoch != epoch) return
        host.publishIfCurrent {
            if (host.account == account && AccountContext.switchEpoch == epoch) {
                checkCampusCardBalance(info.balance, info.pendingAmount, recentTx, account)
            }
        }
    }

    /** 给定已知余额与近期流水执行一次低余额判定（后台检查与前台缓存刷新共用，避免重复请求）。 */
    fun checkCampusCardBalance(
        balance: Double,
        pendingAmount: Double = 0.0,
        recentTransactions: List<Transaction> = emptyList(),
        account: String? = host.account,
    ) {
        if (!host.isCurrent() || host.account != account || !state.isEnabled(ReminderKind.CAMPUS_CARD)) return
        val dailyRate = dailySpendRate(recentTransactions)
        val runway = runwayDays(balance, dailyRate)
        val key = ReminderRules.campusCardLowKey(account)
        val body = state.recordCampusCardCheck(key, balance, runway) {
            val body = ReminderRules.campusCardLowBody(balance, runway, pendingAmount)
            InboxStore.post(OwnInbox.campusCardLow(body, clock()), account)
            body
        } ?: return
        host.deliver(
            ReminderMessage(
                tag = ReminderMessage.CAMPUS_CARD,
                title = "校园卡余额不足",
                text = body,
                route = AppRoute.CampusCard,
            )
        )
    }

    /** 社区回复 / @：一次 GraphQL，只进收纳不弹通知。没登录、没网、被限流都静默跳过，不建基线。 */
    suspend fun community() {
        val enabled = CommunityActivityKind.entries.filterTo(mutableSetOf()) { state.isEnabled(it.reminder) }
        if (enabled.isEmpty()) return
        val session = SecureGithubSession.get()
        val login = session.login.value ?: return
        val items = session.repository.activity(CommunityRepo.OWNER, CommunityRepo.NAME, login).getOrElse {
            Log.w(TAG, "社区本轮跳过：${it.message}")
            return
        }
        val delta = communityDelta(
            items, enabled,
            seen = enabled.associateWith { state.seen(it.reminder) },
            baselined = CommunityActivityKind.entries.filterTo(mutableSetOf()) { state.isBaselined(it.reminder) },
        )
        // 显式写进当前账号那份：后台冷进程里默认账号可能还是空的。
        // 没有账号就写不进收纳，那这批也别标成已读，留到下一轮
        val account = host.account ?: return
        InboxStore.post(delta.fresh.map(OwnInbox::community), account)
        delta.seen.forEach { (kind, ids) -> state.markSeen(kind.reminder, ids) }
        delta.baselined.forEach { state.setBaselined(it.reminder) }
    }

    /** 教务通知有新的一条（桌面用；Android 走自己带小组件的同步）。阻塞的网络调用，调用方在 IO 线程上跑。 */
    fun notice(watch: NoticeWatchState = NoticeWatchState()) {
        if (!watch.enabled) return
        val selected = watch.sources().takeIf { it.isNotEmpty() } ?: return
        val poll = watch.poll(NotificationApi(), selected, todayOnCampus()) { source, e -> Log.w(TAG, "通知来源 ${source.displayName}：${e.message}") } ?: return
        InboxStore.post(poll.fresh.map(OwnInbox::notice))
        // 收件箱写完再推游标：中途被取消时这批公告还算新的
        watch.commit(poll)
        if (poll.toPush.isEmpty()) return
        val lines = poll.toPush.take(MAX_NOTICE_LINES).map { it.title }
        host.deliver(
            ReminderMessage(
                ReminderMessage.NOTICE,
                if (poll.toPush.size == 1) "教务通知" else "${poll.toPush.size} 条新通知",
                lines.first(), AppRoute.Notification, lines = lines,
            ),
        )
    }

    /** 自建待办到点（桌面用，一轮扫一遍；Android 一条待办排一个精确任务）。纯本地，不受开关约束。 */
    fun selfTodos(nowMs: Long) {
        val account = host.account
        for (todo in SelfTodoStore.all(account)) {
            val at = SelfTodoReminderRules.pendingAt(state, todo, nowMs) ?: continue
            if (at > nowMs) continue
            if (host.deliver(SelfTodoReminderRules.message(todo, account))) state.markSeen(ReminderKind.SELF_TODO, listOf(todo.id))
        }
    }

    private companion object {
        const val TAG = "ReminderChecks"
        const val MAX_NOTICE_LINES = 5
    }
}

/** 学堂里「作业 / 测试快截止」的消息：作业截止提醒开着时它已经管了，学堂消息那一路不再报。 */
/** 作业截止提醒已经覆盖的消息类型（[LmsDueCollector] 只报作业，测试快截止仍走学堂消息）。 */
private val DUE_NOTIFICATION_TYPES = setOf("homework_expiring")

/** 学堂消息只报这么近的（毫秒）。 */
private const val MESSAGE_WINDOW_MS = 14L * 24 * 60 * 60 * 1000

/** 学堂消息最多翻这么多页（每页 20 条）：正常两周用不了这么多，只防上游一直回满页。 */
private const val MAX_MESSAGE_PAGES = 50
