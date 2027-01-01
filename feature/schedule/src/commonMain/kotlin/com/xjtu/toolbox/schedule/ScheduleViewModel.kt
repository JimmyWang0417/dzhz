package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.scheduleDiffStore
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.auth.withSessionGuard
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.bus.BusTrips
import com.xjtu.toolbox.venue.VenueOrderCache
import com.xjtu.toolbox.venue.bookings
import com.xjtu.toolbox.venue.toCalendarEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.LocalDate
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.nowOnCampus

internal sealed interface ScheduleEvent {
    data object AuthExpired : ScheduleEvent
    /** 网络课表落地，报一次成功触感。 */
    data object Loaded : ScheduleEvent
    data class Message(val text: String, val long: Boolean = false) : ScheduleEvent
}

/**
 * 日程 tab：课表、考试、教材、自定义日程。挂在主页面上，切 tab 不丢；同一账号只自动加载一次，
 * 用户翻到的历史学期不会被再次加载拽回当前学期。
 *
 * 构造时不读盘：缓存由 [loadInitialData] 在 IO 线程读出后上屏，此前界面显示加载态而不是空状态。
 */
internal class ScheduleViewModel(private val host: ScheduleHost) : ViewModel() {
    private val eventChannel = Channel<ScheduleEvent>(Channel.BUFFERED)
    val events = eventChannel.receiveAsFlow()

    internal var accountId by mutableStateOf(host.login.accountId)
        private set
    // 缓存按账号绑（`:app` 是 DataCache，在构造时就绑好那个账号），切账号后换一份
    private var cache = host.cache(accountId.ifEmpty { null })

    /** 现在绑着的那一个教务取数口。 */
    var activeSource by mutableStateOf<JwxtScheduleSource?>(null); private set
    private var studentId = ""

    var courses by mutableStateOf<List<CourseItem>>(emptyList()); private set
    var exams by mutableStateOf<List<ExamItem>>(emptyList()); private set
    /** 「接下来」的作业截止：只读别处写好的落盘缓存，这里不发请求。 */
    var homeworkDue by mutableStateOf<List<LmsDue>>(emptyList()); private set
    /** 系统日历里今天起 [SYSTEM_CALENDAR_DAYS] 天的日程（用户在设置里打开才有，见 [ScheduleHost.systemCalendarEvents]）。 */
    var systemCalendarEvents by mutableStateOf<List<SystemCalendarEvent>>(emptyList()); private set
    /** 每重读一次加一。近几天的事件没变时 [systemCalendarEvents] 也不变，周视图要靠它知道别的周可能变了。 */
    var calendarRevision by mutableIntStateOf(0); private set
    private val systemCalendar = SystemCalendarRefresher(
        scope = viewModelScope,
        days = SYSTEM_CALENDAR_DAYS,
        today = { nowOnCampus().date },
        load = { from, to -> withContext(host.io) { host.outsideEvents(from, to) } },
        onLoaded = { systemCalendarEvents = it; calendarRevision++ },
        onError = { Log.w(TAG, "system calendar read failed: ${it.message}") },
    )
    var textbooks by mutableStateOf<List<TextbookItem>>(emptyList()); private set
    var textbooksLoading by mutableStateOf(false); private set
    var textbooksError by mutableStateOf<String?>(null); private set
    var textbooksLoaded by mutableStateOf(false); private set
    var textbooksRefreshing by mutableStateOf(false); private set
    /** 后台加载（课程详情顺带取教材）的失败原因，和教材页自己的 [textbooksError] 分开。 */
    var textbooksBackgroundError by mutableStateOf<String?>(null); private set
    private var examsRefreshing = false
    var isLoading by mutableStateOf(true); private set
    /** 所选学期的课表已经上过屏，空课表也算。只看 [courses] 空不空的话，没课的学期每次重新加载都会闪一下骨架屏。 */
    private var scheduleShown = false
    /** 正在读取所选学期。 */
    var isSwitching by mutableStateOf(false); private set
    /** 缓存已显示，后台刷新中。 */
    var isRefreshingFromNetwork by mutableStateOf(false); private set
    private var problem by mutableStateOf<ScheduleLoadProblem?>(null)
    val loginRequired get() = problem?.loginRequired == true
    var errorMessage: String?
        get() = problem?.message
        private set(value) { problem = value?.let { ScheduleLoadProblem(UiText.Raw(it)) } }
    /** 网络失败、正显示缓存。 */
    var showingStaleData by mutableStateOf(false); private set

    var currentWeek by mutableIntStateOf(1)
    /** 实际当前周（0 = 未知），时间线用。 */
    var realCurrentWeek by mutableIntStateOf(0); private set
    /** 「距开学 X 周」/「学期已结束」。 */
    var weekNote by mutableStateOf<String?>(null); private set
    /** 周视图 vs 全学期总览；学期已结束时自动切到总览。 */
    var showAllWeeks by mutableStateOf(false)

    var termList by mutableStateOf<List<String>>(emptyList()); private set
    var selectedTermCode by mutableStateOf(""); private set
    /** 教务的当前学期，用来判断是不是在看历史学期。 */
    var currentTermCode by mutableStateOf(""); private set
    /** 教务确认过的当前学期；[currentTermCode] 在问不到时可能只是推测，自动写系统日历只认这一个。 */
    var confirmedTermCode by mutableStateOf(""); private set
    /** 本次会话里用户主动切过学期：之后的加载不再把视图拽回当前学期。 */
    private var userPickedTerm = false

    var startOfTerm by mutableStateOf<LocalDate?>(null); private set
    var holidayDates by mutableStateOf<Map<LocalDate, String>>(emptyMap()); private set
    /** 仅在教务课表/节假日/开学日期/学期切换落稳时递增；绝不因系统日历变动递增，避免监听回环。 */
    var teachingSyncRevision by mutableIntStateOf(0); private set

    var customCourses by mutableStateOf<List<CustomCourse>>(emptyList()); private set
    var addScheduleDraft by mutableStateOf(CustomCourseDraft())

    // 选上了但没排时间地点的课（#360）
    private var unscheduledAll by mutableStateOf<List<UnscheduledCourse>>(emptyList())
    private var unscheduledDismissed by mutableStateOf<Set<String>>(emptySet())
    private var unscheduledJob: Job? = null

    /** 还要用户处理的未排课：没点忽略，也没照课名填过自定义日程。 */
    val pendingUnscheduled: List<UnscheduledCourse> get() = unfilledUnscheduled.filter { it.id !in unscheduledDismissed }

    /** 点过忽略的，学期页可以恢复。 */
    val ignoredUnscheduled: List<UnscheduledCourse> get() = unfilledUnscheduled.filter { it.id in unscheduledDismissed }

    private val unfilledUnscheduled: List<UnscheduledCourse>
        get() = unscheduledAll.filter { u -> customCourses.none { it.termCode == selectedTermCode && it.courseName.trim() == u.name } }

    /** 本学期课程号 → 学分（课表接口不给，按课程号去全校课程查；学分不变，查到的长期缓存）。 */
    var credits by mutableStateOf<Map<String, Double>>(emptyMap()); private set
    private var creditsJob: Job? = null
    private var creditsJobScopeKey = ""
    private var creditsJobValid: (() -> Boolean)? = null
    private var creditsInFlight: Set<String> = emptySet()
    /** 本次进程里确认全校课程里查不到的课程号：不在每次刷新时重复去问（请求失败的不记，下次再查）。 */
    private val creditsTried = HashSet<String>()

    private fun missingCreditCodes(term: String, existing: Map<String, Double>): List<String> =
        (courses.asSequence().filter { !it.isUserCreated }.map { it.courseCode } +
            unscheduledAll.asSequence().map { it.courseCode })
            .filter { it.isNotBlank() }
            .distinct()
            .filter { it !in existing && "$term/$it" !in creditsTried }
            .toList()

    private suspend fun fetchCreditsForTerm(
        source: JwxtScheduleSource,
        sessionCache: ScheduleCacheStore,
        term: String,
        wanted: List<String>,
        current: () -> Boolean,
    ) {
        if (!current()) return
        val cached = ScheduleCache.readCredits(sessionCache, term)
        val stillWanted = wanted.filter { it !in cached && "$term/$it" !in creditsTried }
        if (stillWanted.isEmpty()) return
        val fresh = try {
            withContext(host.io) { withSessionGuard(current) { source.courseCredits(term, stillWanted) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "course credits failed: ${e.message}")
            return
        }
        // 换了账号的结果不要；同一账号换了学期的照样写进原学期的缓存，只是不刷新界面
        if (!current()) return
        fresh.notFound.forEach { creditsTried += "$term/$it" }
        if (fresh.credits.isEmpty()) return
        val merged = ScheduleCache.readCredits(sessionCache, term) + fresh.credits
        ScheduleCache.writeCredits(sessionCache, term, merged)
        if (term == selectedTermCode) credits = merged
    }

    /** 先上缓存，缺的再按课程号查一次（同时覆盖已排课与未排课）。 */
    fun loadCredits() {
        val term = selectedTermCode.takeIf { it.isNotEmpty() } ?: return
        val sessionCache = cache
        credits = ScheduleCache.readCredits(sessionCache, term)
        val wanted = missingCreditCodes(term, credits)
        if (wanted.isEmpty()) return
        val source = activeSource ?: return
        val scopeKey = "$accountId/$term"
        val previous = creditsJob?.takeIf { it.isActive }
        val sameScope = creditsJobScopeKey == scopeKey && previous != null && creditsJobValid?.invoke() == true
        if (sameScope && wanted.all { it in creditsInFlight }) return
        if (!sameScope) {
            previous?.cancel()
            creditsInFlight = emptySet()
        }
        val current = captureScheduleSession()
        creditsJobScopeKey = scopeKey
        creditsJobValid = current
        creditsInFlight = creditsInFlight + wanted
        val chainedJob = if (sameScope) previous else null
        val launchedJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            val self = coroutineContext[Job]
            try {
                if (chainedJob != null) {
                    try {
                        chainedJob.join()
                    } catch (e: CancellationException) {
                        chainedJob.cancel()
                        throw e
                    }
                }
                fetchCreditsForTerm(source, sessionCache, term, wanted, current)
            } finally {
                if (creditsJob === self) {
                    creditsJob = null
                    creditsJobValid = null
                    creditsInFlight = emptySet()
                }
            }
        }
        creditsJob = launchedJob
        launchedJob.start()
    }

    /** 先上缓存，再从教务拉一次；拉不到保留缓存。 */
    fun loadUnscheduled() {
        val term = selectedTermCode.takeIf { it.isNotEmpty() } ?: return
        val sessionCache = cache
        unscheduledAll = ScheduleCache.readUnscheduled(sessionCache, term)
        unscheduledDismissed = unscheduledStore().getStringSet(dismissedKey(term)).orEmpty()
        if (unscheduledAll.any { it.courseCode.isNotBlank() }) loadCredits()
        val source = activeSource ?: return
        unscheduledJob?.cancel()
        val current = captureScheduleSession()
        unscheduledJob = viewModelScope.launch {
            val fresh = try {
                withContext(host.io) { withSessionGuard(current) { source.unscheduled(term) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "unscheduled courses failed: ${e.message}")
                return@launch
            }
            if (!current() || term != selectedTermCode) return@launch
            unscheduledAll = fresh
            ScheduleCache.writeUnscheduled(sessionCache, term, fresh)
            if (fresh.any { it.courseCode.isNotBlank() }) loadCredits()
        }
    }

    fun ignoreUnscheduled(id: String) = saveIgnored(unscheduledDismissed + id)

    fun restoreUnscheduled(id: String) = saveIgnored(unscheduledDismissed - id)

    private fun saveIgnored(ids: Set<String>) {
        val term = selectedTermCode.takeIf { it.isNotEmpty() } ?: return
        unscheduledDismissed = ids
        unscheduledStore().putStringSet(dismissedKey(term), unscheduledDismissed)
    }

    // 忽略记录是用户的选择，不放 DataCache：那份缓存每次升级都会清空（#844）
    private fun unscheduledStore() = com.xjtu.toolbox.platform.keyValueStore("schedule_unscheduled" + AccountContext.safeSuffix())
    private fun dismissedKey(term: String) = "dismissed_$term"

    /** 「填时间地点」：课名、教师、周次先填进新建日程的草稿。 */
    fun draftFromUnscheduled(u: UnscheduledCourse) {
        addScheduleDraft = CustomCourseDraft(
            courseName = u.name,
            note = u.teacher.takeIf { it.isNotEmpty() }?.let { ScheduleStrings.current.unscheduledTeacherNote(it) }.orEmpty(),
            selectedWeeks = parseWeeksText(u.weeksText).toSet(),
        )
    }
    /** 待确认的冲突：(要保存的, 与之冲突的)。 */
    internal data class PendingCustomCourseSave(
        val courses: List<CustomCourse>,
        val savedConflicts: List<CustomCourse>,
        val batchOverlaps: List<CustomCourseConflicts.BatchOverlap>,
    )

    internal var pendingSave by mutableStateOf<PendingCustomCourseSave?>(null)

    /** 教务给的当前所选学期总周数（含考试周），随开学日期一起查到；0 为不知道。 */
    private var termWeeks by mutableIntStateOf(0)

    /**
     * 学期周数，见 [TermWeeks.total]。
     * 在协程里直接读 [courses] 拿到的是最新值，不存在「课表刚到、周数还是旧的」的中间态。
     */
    val totalWeeks by derivedStateOf { TermWeeks.total(termWeeks, courses) }

    private var loadJob: Job? = null
    var initialLoadPending by mutableStateOf(false); private set
    private var loadGen = 0
    private var loadedAccount: String? = null
    private var loadedAt = 0L
    private var loginWatch: Job? = null
    private var lastSource = if (host.trackScheduleSource) SettingsStore().scheduleSource else null
    private var attemptingAutoLogin = false

    init {
        // 自定义日程订阅：学期或账号一变就换一条订阅
        viewModelScope.launch {
            snapshotFlow { selectedTermCode to accountId }.distinctUntilChanged().collectLatest { (term, accountId) ->
                if (term.isEmpty()) return@collectLatest
                host.customCourses.observeByTerm(accountId, term).collect { customCourses = it }
            }
        }
        // 日程里出现过的课名交给 ScheduleColorSeen：收纳里给自建待办挑色时，列的就是这些课的颜色
        // （自选色 + 按课名哈希的默认色）。教务课由课表缓存的读取顺手记，这里补上「自建日程」那部分。
        if (host.rememberCourseNames) viewModelScope.launch {
            snapshotFlow { courses.map { it.courseName } + customCourses.map { it.courseName } }
                .distinctUntilChanged()
                .collect { names -> withContext(host.io) { ScheduleColorSeen.note(names) } }
        }
    }

    /** 开学日期和教务给的总周数一起落盘；是正在看的学期就同步周数。 */
    private fun saveTermStart(source: JwxtScheduleSource, term: String, date: LocalDate) {
        val weeks = source.termWeeksOf(term)
        ScheduleCache.writeStartDate(cache, term, date, weeks)
        if (weeks != null && term == selectedTermCode) termWeeks = weeks
    }

    /** 添加 / 编辑日程弹窗用的周数：教务课表为空时退到自定义日程里最长的，再退到默认周数。 */
    fun editableWeeks(): Int = totalWeeks.takeIf { it > 0 }
        ?: customCourses.maxOfOrNull { it.weekBits.length }?.takeIf { it > 0 }
        ?: TermWeeks.DEFAULT_TOTAL_WEEKS

    fun termLabel(code: String): String = ScheduleTermStore.display(code, cache, activeSource)

    private fun send(event: ScheduleEvent) { viewModelScope.launch { eventChannel.send(event) } }

    // ── 绑定：账号、会话、学号 ──

    fun bind() {
        val account = host.login.accountId
        this.studentId = host.login.studentId
        bindSource(host.session.source)
        if (account == loadedAccount) {
            // 隔了一阵子再切回这个 tab：静默刷新一次（用户切过的学期保留）
            if (Clock.System.now().toEpochMilliseconds() - loadedAt > STALE_MS && !isLoading && !isSwitching && !isRefreshingFromNetwork) loadInitialData()
            return
        }
        if (loadedAccount != null) resetForAccountSwitch(account)
        loadedAccount = account
        accountId = account
        loadInitialData()
        val holidayCache = cache
        val current = captureScheduleSession()
        viewModelScope.launch {
            // 课表先读缓存上屏，节假日网络结果回来时再补写过滤后的缓存。
            try {
                withSessionGuard(current) {
                    val refreshed = host.holidays.refresh(holidayCache)
                    reconcileHolidays(holidayCache, current, refreshed)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {}
            val due = withContext(host.io) {
                if (ScheduleCapability.DUE_HOMEWORK in host.honored) {
                    // 缓存为周报留了一周多的旧截止；日程页只列截止不早于一天前的
                    val cutoff = Clock.System.now() - 1.days
                    runCatching {
                        host.dueHomeworks(account).filter { d ->
                            !d.exam && (com.xjtu.toolbox.lms.lmsInstant(d.deadline)?.let { it > cutoff } ?: true)
                        }
                    }.getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            if (current()) homeworkDue = due
        }
    }

    private suspend fun reconcileHolidays(
        holidayCache: ScheduleCacheStore,
        ownsSchedule: () -> Boolean,
        holidays: Map<LocalDate, String>,
    ) {
        if (holidays.isEmpty()) return

        ScheduleCache.courseWriteMutex.withLock {
            val viewing = withContext(Dispatchers.Main.immediate) {
                if (!ownsSchedule()) return@withContext null
                holidayDates = holidays
                selectedTermCode
            } ?: return@withLock
            val updated = withContext(host.io) {
                val current = ScheduleCache.readCurrentTerm(holidayCache).orEmpty()
                buildMap {
                    for (term in setOf(viewing, current)) {
                        if (term.isBlank()) continue
                        val start = ScheduleCache.readStartDate(holidayCache, term) ?: continue
                        val raw = ScheduleCache.readRawCourses(holidayCache, term, Long.MAX_VALUE) ?: continue
                        val optimized = ScheduleCache.filterByHolidays(raw, start, holidays)
                        if (optimized == ScheduleCache.readOptimizedCourses(holidayCache, term, Long.MAX_VALUE)) continue
                        checkSessionGuard()
                        if (persistFilteredCourses(holidayCache, term, optimized)) put(term, optimized)
                    }
                }
            }
            withContext(Dispatchers.Main.immediate) {
                if (!ownsSchedule() || updated.isEmpty()) return@withContext
                updated[selectedTermCode]?.let { courses = it }
                teachingSyncRevision++
                host.onScheduleSynced()
            }
        }
    }

    private fun persistFilteredCourses(cache: ScheduleCacheStore, term: String, courses: List<CourseItem>): Boolean {
        ScheduleCache.writeOptimizedCourses(cache, term, courses)
        // 某些缓存实现会吞掉写入错误，回读确认后再发布。
        return ScheduleCache.readOptimizedCourses(cache, term, Long.MAX_VALUE) == courses
    }

    /** 换账号：上一个账号的数据、教材、学期与周次一律清掉，免得新账号看到别人的。 */
    private fun resetForAccountSwitch(account: String) {
        cache = host.cache(account.ifEmpty { null })
        scheduleShown = false
        courses = emptyList()
        exams = emptyList()
        customCourses = emptyList()
        unscheduledJob?.cancel()
        unscheduledJob = null
        unscheduledAll = emptyList()
        unscheduledDismissed = emptySet()
        creditsJob?.cancel()
        creditsJob = null
        creditsJobScopeKey = ""
        creditsJobValid = null
        creditsInFlight = emptySet()
        credits = emptyMap()
        homeworkDue = emptyList()
        addScheduleDraft = CustomCourseDraft()
        pendingSave = null
        textbooks = emptyList()
        textbooksLoaded = false
        textbooksLoading = false
        textbooksRefreshing = false
        textbooksError = null
        textbooksBackgroundError = null
        termList = emptyList()
        selectedTermCode = ""
        termWeeks = 0
        currentTermCode = ""
        confirmedTermCode = ""
        userPickedTerm = false
        startOfTerm = null
        currentWeek = 1
        realCurrentWeek = 0
        weekNote = null
        showAllWeeks = false
        showingStaleData = false
        errorMessage = null
    }

    private fun bindSource(source: JwxtScheduleSource?) {
        if (source === activeSource) return
        val appeared = source != null && activeSource == null && loadedAccount != null
        setSource(source)
        // 先进来时还没登录、稍后教务会话才就绪：补一次在线刷新
        if (appeared && !isLoading && !isSwitching && !isRefreshingFromNetwork) loadInitialData()
    }

    private fun setSource(source: JwxtScheduleSource?) {
        activeSource = source
        watchLogin()
    }

    /**
     * site 存在 ≠ 已登录：冷启动时 CAS 登录是异步的，首屏请求常被登录页顶包、落成「本学期没有课程」。
     * 轮询 hasLogin，登录一完成就补一次加载；最多等 5 分钟。
     */
    private fun watchLogin() {
        loginWatch?.cancel()
        if (activeSource == null || host.session.isLoggedIn) return
        loginWatch = viewModelScope.launch {
            repeat(300) {
                if (host.session.isLoggedIn) {
                    if (!isSwitching && !isRefreshingFromNetwork) loadInitialData()
                    return@launch
                }
                delay(1_000)
            }
        }
    }

    /** 没会话但有凭据、网络在线：后台登一次教务。 */
    fun autoLoginIfNeeded() {
        if (activeSource != null || !host.login.hasCredentials || attemptingAutoLogin) return
        // 联网判定走宿主槽位：`:app` 是 ConnectivityManager，桌面端没有这一档（默认视为在线）。
        if (!host.isOnline()) return
        attemptingAutoLogin = true
        val current = captureScheduleSession()
        viewModelScope.launch {
            try {
                withContext(host.io) { withSessionGuard(current) { host.session.ensureLogin() } }
                    .let { if (current()) bindSource(it) }
            } catch (_: Exception) {}
            attemptingAutoLogin = false
        }
    }

    /** 设置里换了「当前学期课表来源」以后回到这里：按新来源重新加载。 */
    fun onResume() {
        // 在设置里刚开/关了系统日历、或在日历 App 里改了日程，回来就重读（本地读，不联网）
        refreshSystemCalendar(nowOnCampus().date)
        if (!host.trackScheduleSource) return
        val now = SettingsStore().scheduleSource
        if (now == lastSource) return
        lastSource = now
        if (!isLoading && !isSwitching && !isRefreshingFromNetwork) loadInitialData()
    }

    /** 重读系统日历：[today] 起 [SYSTEM_CALENDAR_DAYS] 天（查询时前后各多一天），够今日和「接下来」用。 */
    fun refreshSystemCalendar(today: LocalDate) = systemCalendar.refresh(today)

    /** 日程页在前台时调用：监听系统日历库变化，防抖后重读；调用方取消（退到后台）即注销监听。 */
    suspend fun watchSystemCalendar() = systemCalendar.watch(
        // 场馆订单、要坐的校车变了也重读：它们和系统日历一起进时间轴
        merge(host.systemCalendarChanges(), VenueOrderCache.revision.drop(1).map { }, BusTrips.revision.drop(1).map { }),
        host::onSystemCalendarChanged,
    )

    /** 把要坐的校车移出日程，提醒一起撤掉；每周重复的只去掉这一天。 */
    fun leaveBus(event: SystemCalendarEvent) = BusTrips.cancel(accountId, event.originId, event.begin.toLocalDateTime(CampusTimeZone).date)

    /** 把系统日历的一条填进新建日程的草稿；全天的、不在本学期的填不了，返回 false。 */
    fun draftFromCalendar(event: SystemCalendarEvent): Boolean {
        val start = startOfTerm ?: return false
        val course = event.toCustomCourse("", selectedTermCode, start, editableWeeks()) ?: return false
        addScheduleDraft = CustomCourseDraft(
            courseName = course.courseName,
            location = course.location,
            dayOfWeek = course.dayOfWeek,
            startHour = course.startMinuteOfDay / 60,
            startMinute = course.startMinuteOfDay % 60,
            endHour = course.endMinuteOfDay / 60,
            endMinute = course.endMinuteOfDay % 60,
            selectedWeeks = course.toCourseItem().getWeeks().toSet(),
        )
        return true
    }

    /** 待确认导入的 ICS：可导入的自建日程，以及跳过的条数（全天、跨天、学期外、已有）。 */
    class IcsPreview(val courses: List<CustomCourse>, val skipped: Int)

    var icsPreview by mutableStateOf<IcsPreview?>(null)

    fun previewIcs(text: String) {
        viewModelScope.launch {
            val start = startOfTerm
            val term = selectedTermCode
            if (start == null || term.isEmpty()) {
                eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.icsNeedTermInfo))
                return@launch
            }
            val weeks = editableWeeks()
            val account = accountId
            val events = withContext(Dispatchers.Default) {
                IcsImport.parse(text, TermWeeks.dateOf(start, 1, 1), TermWeeks.dateOf(start, weeks, 7))
            }
            if (events == null) {
                eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.icsInvalidFile))
                return@launch
            }
            // 同一份文件再导一次不重复加
            val fresh = events.withoutSaved(host.customCourses.getByTerm(account, term), start)
            val usable = fresh.filter { it.toCustomCourse(account, term, start, weeks) != null }
            if (usable.isEmpty()) {
                eventChannel.send(ScheduleEvent.Message(
                    if (events.isEmpty()) ScheduleStrings.current.icsNoEventsInTerm else ScheduleStrings.current.icsNoneImportable, long = true,
                ))
                return@launch
            }
            icsPreview = IcsPreview(usable.toCustomCourses(account, term, start, weeks), events.size - usable.size)
        }
    }

    /**
     * 整批在一次写入里落地：中途失败或离页，一条也不留；失败后预览放回去，可以直接再点导入。
     * 写入保护内再核一遍「已有」：预览之后同一份文件已导过的条目不重复加。
     */
    fun importIcs() {
        val preview = icsPreview ?: return
        icsPreview = null
        viewModelScope.launch {
            var pending = preview.courses
            val saved = try {
                while (pending.isNotEmpty()) {
                    val existing = host.customCourses.saveTogether(pending, replacing = emptyList()) { current ->
                        val keys = current.mapTo(HashSet(), CustomCourse::entryKey)
                        pending.filter { it.entryKey() in keys }.takeIf { it.isNotEmpty() }
                    } ?: break
                    pending = pending - existing.toSet()
                }
                pending.size
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                icsPreview = preview
                eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.icsImportFailed(FriendlyError.of(e, ScheduleStrings.current.icsActionImport)), long = true))
                return@launch
            }
            customCourses = host.customCourses.getByTerm(accountId, selectedTermCode)
            host.onScheduleSynced()
            eventChannel.send(ScheduleEvent.Message(if (saved == 0) ScheduleStrings.current.icsAlreadyImported else ScheduleStrings.current.icsImportedCount(saved)))
        }
    }

    /** 错误页的重试：没会话先登录，有会话强制重新认证一次。 */
    fun retry() {
        val bound = activeSource
        val retryGen = loadGen
        errorMessage = null
        isLoading = true
        val current = captureScheduleSession()
        viewModelScope.launch {
            if (bound == null && host.login.hasCredentials) {
                attemptingAutoLogin = true
                try {
                    withContext(host.io) { withSessionGuard(current) { host.session.ensureLogin(userInitiated = true) } }
                        .let { if (current()) setSource(it) }
                } catch (_: Exception) {}
                attemptingAutoLogin = false
            } else if (bound != null) {
                try {
                    withContext(host.io) { withSessionGuard(current) { host.session.reAuthenticate() } }
                } catch (_: Exception) {}
            }
            if (retryGen == loadGen) {
                if (current()) loadInitialData() else isLoading = false
            }
        }
    }

    // ── 课表 ──

    /** 课表走用户选的来源；历史学期和非教务源取不到时退回教务，见 ScheduleSourceRouter。 */
    /** 最近一次课表实际来自哪个系统（`ScheduleSourceRouter` 记的那个键）。 */
    private var lastServedSourceKey = ""

    /** 最近一次取到的是不是没合进调停课的原样：不拿它比对变动，也不推进比对用的快照。 */
    private var lastServedWithoutChanges = false

    /** 按用户选的来源取整学期课表；「这一次实际来自哪个系统」由 [ServedSchedule] 带回。 */
    private suspend fun fetchSchedule(source: JwxtScheduleSource, term: String, userInitiated: Boolean = false): ServedSchedule =
        try {
            host.session.fetchSchedule(source, term, userInitiated).also {
                checkSessionGuard()
                lastServedSourceKey = it.sourceKey
                lastServedWithoutChanges = false
            }
        } catch (e: ScheduleChangesMissing) {
            checkSessionGuard()
            // 有上次的就留着上次的；一份都没有时，没调过课的原样也比整页空着强
            if (ScheduleCache.readRawCourses(cache, term, Long.MAX_VALUE) != null) throw e
            lastServedWithoutChanges = true
            ServedSchedule(e.courses, lastServedSourceKey)
        }

    private fun readCachedTerms(): List<String> = ScheduleCache.readTermList(cache)

    /** 只重算本地周次，不拉网络，也不把用户手动翻到的周次跳回今天。 */
    fun refreshClock(today: LocalDate) {
        val start = startOfTerm ?: return
        val old = realCurrentWeek
        val status = TermWeeks.statusOf(start, totalWeeks, TermWeeks.firstTeachWeekOf(courses), today)
        realCurrentWeek = (status as? TermWeeks.Status.InTerm)?.week ?: 0
        weekNote = TermWeeks.noteOf(status)
        if (old > 0 && currentWeek == old) currentWeek = TermWeeks.displayWeekOf(status)
    }

    private fun applyTermStart(startDate: LocalDate) {
        startOfTerm = startDate
        try {
            val status = TermWeeks.statusOf(
                startOfTerm = startDate,
                totalWeeks = totalWeeks,
                firstTeachWeek = TermWeeks.firstTeachWeekOf(courses),
            )
            if (status is TermWeeks.Status.InTerm) realCurrentWeek = status.week
            if (status is TermWeeks.Status.AfterTerm) showAllWeeks = true
            currentWeek = TermWeeks.displayWeekOf(status)
            weekNote = TermWeeks.noteOf(status)
        } catch (_: Exception) {
            currentWeek = 1
            weekNote = null
        }
    }

    private fun selectTerm(newTermCode: String) {
        if (selectedTermCode == newTermCode) return
        selectedTermCode = newTermCode
        scheduleShown = false
        courses = emptyList()
        customCourses = emptyList()
        exams = emptyList()
        textbooksLoaded = false
        textbooks = emptyList()
        startOfTerm = null
        termWeeks = 0
        currentWeek = 1
        realCurrentWeek = 0
        weekNote = null
        showAllWeeks = false
    }

    /** 只画这个学期自己的数据；返回是否缓存过课程，空课表也算。 */
    private suspend fun paintCache(term: String): Boolean {
        if (term.isEmpty()) return false
        val cachedCourses = ScheduleCache.readCourses(cache, term, host.rememberCourseNames)
        val cachedExams = ScheduleCache.readExams(cache, term)
        val start = ScheduleCache.readStartDate(cache, term)
        val weeks = ScheduleCache.totalWeeks(cache, term, emptyList())
        withContext(Dispatchers.Main.immediate) {
            selectTerm(term)
            checkSessionGuard()
            courses = cachedCourses.orEmpty()
            if (cachedCourses != null) scheduleShown = true
            exams = cachedExams.orEmpty()
            termWeeks = weeks
            startOfTerm = start
            start?.let(::applyTermStart)
        }
        return cachedCourses != null
    }

    internal fun captureScheduleSession(): () -> Boolean {
        val current = host.captureSession()
        val account = host.login.accountId
        val epoch = AccountContext.switchEpoch
        val jobCache = cache
        return {
            current() && host.login.accountId == account && cache === jobCache &&
                (!host.trackScheduleSource || AccountContext.switchEpoch == epoch)
        }
    }

    private fun requireCurrent(current: () -> Boolean) {
        if (!current()) throw StaleSessionOperation()
    }

    private fun showOfflineSchedule(hasCachedCourses: Boolean) {
        showingStaleData = hasCachedCourses
        problem = offlineScheduleProblem(hasCachedCourses, accountId, host.login.hasCredentials)
    }

    /** 初始加载：有缓存先上屏，课表接口一到就停转圈；考试 / 学期列表后台补。 */
    fun loadInitialData() {
        loadJob?.cancel()
        initialLoadPending = true
        errorMessage = null
        if (!scheduleShown) isLoading = true
        isRefreshingFromNetwork = false
        showingStaleData = false
        val gen = ++loadGen
        isSwitching = false
        loadedAt = Clock.System.now().toEpochMilliseconds()
        val source = activeSource
        // 切账号时 SessionManager 原地重配，source 背后的站点会换成新账号的会话；
        // 每次联网结果落地前核对账号，变了就按取消处理，既不刷界面也不写缓存
        val current = captureScheduleSession()
        fun ensureSameAccount() {
            requireCurrent { current() && gen == loadGen }
        }
        var suggestion: String? = null
        loadJob = viewModelScope.launch {
            try {
                withContext(host.io) {
                    withSessionGuard(current) guarded@{
                        val cachedTerms = readCachedTerms()
                        if (cachedTerms.isNotEmpty()) termList = cachedTerms
                        val lastTerm = ScheduleCache.readLastTerm(cache) ?: cachedTerms.firstOrNull().orEmpty()
                        currentTermCode = ScheduleCache.readCurrentTerm(cache).orEmpty()
                        confirmedTermCode = ScheduleCache.readConfirmedCurrentTerm(cache).orEmpty()
                        val hasCachedCourses = paintCache(lastTerm)
                        // 先画缓存、再联网：这时还不知道网络行不行，「仅展示缓存」等真失败了再标（见 fallBackToCache）
                        if (hasCachedCourses) {
                            isLoading = false
                            isRefreshingFromNetwork = source != null
                        }
                        if (source == null) {
                            ensureSameAccount()
                            showOfflineSchedule(hasCachedCourses)
                            return@guarded
                        }
                        try {
                            suggestion = loadOnline(source, lastTerm, ::ensureSameAccount)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // 会话失效原样抛给外层（`:core` 那个标记接口不是 Throwable，
                            // `catch` 抓不了接口 ⇒ 抓 Exception 再判，与加餐券/评教同一条缝）
                            if (e is SessionExpiredFailure) throw e
                            ensureSameAccount()
                            fallBackToCache(e)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!current()) return@launch
                onLoadFailed(e, ScheduleStrings.current.actionLoadSchedule)
            } finally {
                if (gen == loadGen) {
                    initialLoadPending = false
                    isLoading = false
                    isRefreshingFromNetwork = false
                    if (current()) {
                        teachingSyncRevision++
                        host.onScheduleSynced()
                    }
                }
            }
            if (!current()) return@launch
            suggestion?.takeIf { it != selectedTermCode }?.let { target ->
                switchTerm(target, byUser = false)
                eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.msgSwitchedToExpectedTerm(termLabel(target)), long = true))
            }
        }
    }

    /** 整个学期没取到。登录失效时页面留在原处：有缓存就照常显示，没有缓存要说明原因，不能显示成没有课。 */
    private suspend fun onLoadFailed(e: Exception, action: String) {
        if (e !is SessionExpiredFailure || !scheduleShown) errorMessage = FriendlyError.of(e, action)
        if (e is SessionExpiredFailure) eventChannel.send(ScheduleEvent.AuthExpired)
    }

    /**
     * 学期接口和课表并行：有上次学期时先按缓存学期拉课表立刻上屏，学期代码回来再对一下。
     * 返回要自动切过去的学期（当前学期没课、按日期推算的学期有课时），否则 null。
     */
    private suspend fun loadOnline(source: JwxtScheduleSource, lastTerm: String, ensureSameAccount: () -> Unit): String? = supervisorScope {
        val diffAccount = accountId.ifEmpty { null }
        var termLookedUp = true
        val termDeferred = async {
            try {
                source.currentTerm()
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) throw e
                termLookedUp = false
                Log.w(TAG, "getCurrentTerm failed, trying cache", e)
                // 教务的「当前学期」接口偶发返回空行或超时：按日期推一个，别把整页拖成错误页
                lastTerm.ifEmpty { XjtuTime.expectedTermCode() ?: throw RuntimeException(ScheduleStrings.current.errNoCachedTermRetry) }
            }
        }
        val schedulePrefetch = lastTerm.takeIf { it.isNotEmpty() }?.let { cached ->
            async {
                try {
                    fetchSchedule(source, cached).courses
                } catch (e: Exception) {
                    if (e is SessionExpiredFailure) throw e
                    null
                }
            }
        }
        val examsDeferred = async {
            val termForExam = lastTerm.ifEmpty { termDeferred.await() }
            try {
                source.examSchedule(termForExam)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) throw e
                Log.w(TAG, "getExamSchedule failed; keeping cached/empty exams", e)
                // null = 没拉到：保留现有显示和缓存；空列表 = 教务确认没有考试，要覆盖旧缓存
                null
            }
        }
        val startDateDeferred = async {
            val termForStart = lastTerm.ifEmpty { termDeferred.await() }
            try { source.termStartDate(termForStart) } catch (_: Exception) { null }
        }
        val termListDeferred = async { try { source.termList() } catch (_: Exception) { emptyList() } }

        /** 初次加载网络课表时写缓存、通知首页并检查变更。 */
        suspend fun paintCourses(termCode: String, freshCourses: List<CourseItem>, startDate: LocalDate?) = ScheduleCache.courseWriteMutex.withLock {
            ensureSameAccount()
            val holidays = holidayDates.ifEmpty { host.holidays.peekCached(cache) }
            if (holidays.isNotEmpty()) holidayDates = holidays
            // 比对象不比 JSON 文本：新旧版本写出的格式不同，逐字比较会误报「日程有更新」
            val cachedOptimized = ScheduleCache.readOptimizedCourses(cache, termCode, Long.MAX_VALUE)
            val optimized = ScheduleCache.filterByHolidays(freshCourses, startDate, holidays)
            val contentChanged = cachedOptimized == null || cachedOptimized != optimized
            if (courses.isEmpty() || contentChanged) courses = optimized
            scheduleShown = true
            showingStaleData = false
            isLoading = false
            isRefreshingFromNetwork = false
            send(ScheduleEvent.Loaded)
            ScheduleCache.storeFreshCourses(cache, termCode, freshCourses, holidays, startDate)
            // 开学日期先落盘再叫醒首页：Hero 缺它就显示「课表还没同步」
            if (startDate != null) saveTermStart(source, termCode, startDate)
            teachingSyncRevision++
            host.onScheduleSynced()
            if (contentChanged && cachedOptimized != null) send(ScheduleEvent.Message(ScheduleStrings.current.msgScheduleUpdated))
            // 用未过滤节假日的课表比，否则放假会被误判成「课被取消了」
            if (host.trackScheduleSource && !lastServedWithoutChanges) {
                ensureSameAccount()
                val prefs = scheduleDiffStore(diffAccount)
                val changes = ScheduleDiff.diffAndStore(prefs, termCode, freshCourses, lastServedSourceKey)
                ScheduleDiff.summarize(changes)?.let { msg ->
                    ScheduleDiff.setPending(prefs, msg)
                    // 屁岱气泡：只有本端有统一消息那一档时才冒（见 ScheduleCapability.SCHEDULE_CHANGE_BUBBLE）
                    ensureSameAccount()
                    if (ScheduleCapability.SCHEDULE_CHANGE_BUBBLE in host.honored) {
                        host.postScheduleChange(changes.joinToString("\n") { it.line() }, diffAccount)
                    }
                    send(ScheduleEvent.Message(msg, long = true))
                }
            }
        }

        val prefetched = schedulePrefetch?.await()
        if (prefetched != null) paintCourses(lastTerm, prefetched, startOfTerm)

        val termCode = termDeferred.await()
        ensureSameAccount()
        // 没问到时 termCode 只是上次看的学期：不落盘，也不盖掉已知的当前学期，否则旧课会被自动写进系统日历
        if (termLookedUp) {
            settleCurrentTerm(source, cache, termCode)
        } else if (currentTermCode.isEmpty()) {
            currentTermCode = termCode
        }
        // 用户本次主动切过学期时，不要再把视图拽回当前学期
        val keepUserTerm = userPickedTerm && lastTerm.isNotEmpty() && lastTerm != termCode
        if (!keepUserTerm) {
            withContext(Dispatchers.Main.immediate) { ensureSameAccount(); selectTerm(termCode) }
            ensureSameAccount()
            ScheduleCache.writeLastTerm(cache, termCode)
        }
        if (!keepUserTerm && termCode != lastTerm && lastTerm.isNotEmpty()) {
            if (paintCache(termCode)) {
                isLoading = false
                isRefreshingFromNetwork = true
            }
            schedulePrefetch?.cancel()
            examsDeferred.cancel()
            startDateDeferred.cancel()
            val freshCourses = fetchSchedule(source, termCode).courses
            val startDate = try { source.termStartDate(termCode) } catch (_: Exception) { startOfTerm }
            paintCourses(termCode, freshCourses, startDate)
            if (startDate != null) applyTermStart(startDate)
            val freshExams = try { source.examSchedule(termCode) } catch (_: Exception) { null }
            ensureSameAccount()
            // 成功就写，空列表也写：否则撤销的考试还留在缓存里，小组件照样显示
            if (freshExams != null) {
                exams = freshExams
                ScheduleCache.writeExams(cache, termCode, freshExams)
            }
        } else {
            // 留在用户选的学期时认那一个学期：prefetch / 考试 / 开学日期本来就是按 lastTerm 发的
            val viewTerm = if (keepUserTerm) lastTerm else termCode
            suspend fun settleExams() {
                val freshExams = examsDeferred.await()
                ensureSameAccount()
                if (freshExams != null) {
                    exams = freshExams
                    ScheduleCache.writeExams(cache, viewTerm, freshExams)
                }
            }
            val freshCourses = prefetched ?: try {
                fetchSchedule(source, viewTerm).courses
            } catch (e: ScheduleChangesMissing) {
                // 课表留着上次的，已经取到的考试照样更新
                settleExams()
                throw e
            }
            if (prefetched == null) paintCourses(viewTerm, freshCourses, startOfTerm)
            val startDate = startDateDeferred.await() ?: startOfTerm
            ScheduleCache.courseWriteMutex.withLock {
                ensureSameAccount()
                if (startDate != null) {
                    saveTermStart(source, viewTerm, startDate)
                    if (ScheduleCache.readStartDate(cache, viewTerm) != startDate) return@withLock
                    // 下拉刷新可能已经写入了比首次请求更新的原始课表。
                    val raw = ScheduleCache.readRawCourses(cache, viewTerm, Long.MAX_VALUE) ?: freshCourses
                    val optimized = ScheduleCache.filterByHolidays(raw, startDate, holidayDates)
                    if (!persistFilteredCourses(cache, viewTerm, optimized)) return@withLock
                    courses = optimized
                    applyTermStart(startDate)
                    teachingSyncRevision++
                    host.onScheduleSynced()
                }
            }
            settleExams()
        }
        // 换季那几周教务的「当前学期」常还指着短学期 / 暑假，课表是空的：按日期推一个学期探一下
        var suggestion: String? = null
        if (!keepUserTerm && courses.isEmpty()) {
            val expected = XjtuTime.expectedTermCode()
            if (expected != null && expected != termCode) {
                val probe = try { fetchSchedule(source, expected).courses } catch (_: Exception) { emptyList() }
                if (probe.isNotEmpty()) suggestion = expected
            }
        }
        val availableTerms = (termListDeferred.await() + readCachedTerms()).distinct()
        ensureSameAccount()
        mergeTermNames(source, cache)
        ensureSameAccount()
        if (availableTerms.isNotEmpty()) {
            termList = availableTerms
            ScheduleCache.writeTermList(cache, availableTerms)
        }
        suggestion
    }

    /** 记下问到的当前学期；教务没给、按日期推的只用来显示，不算确认过。 */
    private fun settleCurrentTerm(source: JwxtScheduleSource, cache: ScheduleCacheStore, term: String) {
        val confirmed = source.isConfirmedTerm(term)
        currentTermCode = term
        confirmedTermCode = if (confirmed || confirmedTermCode == term) term else ""
        ScheduleCache.writeCurrentTerm(cache, term, confirmed)
    }

    private suspend fun mergeTermNames(source: JwxtScheduleSource, cache: ScheduleCacheStore) {
        val names = try {
            source.termNames()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        checkSessionGuard()
        ScheduleTermStore.merge(cache, names)
    }

    private suspend fun fallBackToCache(e: Exception) {
        if (courses.isNotEmpty()) {
            showingStaleData = true
            isRefreshingFromNetwork = false
            if (termList.isEmpty()) readCachedTerms().takeIf { it.isNotEmpty() }?.let { termList = it }
            send(ScheduleEvent.Message(ScheduleStrings.current.msgNetworkStale, long = true))
            Log.w(TAG, "Network failed, showing cached data", e)
            return
        }
        Log.w(TAG, "Online failed, falling back to cache", e)
        val terms = readCachedTerms()
        if (terms.isNotEmpty()) termList = terms
        val fallbackTerm = selectedTermCode.ifEmpty { terms.firstOrNull().orEmpty() }
        if (!paintCache(fallbackTerm)) throw RuntimeException(ScheduleStrings.current.errNoCachedScheduleRetry)
        showingStaleData = true
        isRefreshingFromNetwork = false
        send(ScheduleEvent.Message(ScheduleStrings.current.msgNetworkCached, long = true))
    }

    /** 下拉刷新：刷新正在看的学期，不去拉当前学期再把视图切回去。 */
    fun refreshSchedule() {
        val source = activeSource ?: return
        if (isRefreshingFromNetwork) return
        isRefreshingFromNetwork = true
        val gen = loadGen
        val cache = this.cache
        val viewing = selectedTermCode
        val current = captureScheduleSession()
        viewModelScope.launch {
            try {
                withContext(host.io) {
                    withSessionGuard(current) guarded@{
                        // 没问到就留空，不拿正在看的学期顶替当前学期
                        var fallbackTerm = ""
                        val actualCurrent = try {
                            source.currentTerm()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            fallbackTerm = viewing.ifEmpty { readCachedTerms().firstOrNull() ?: throw e }
                            ""
                        }
                        if (!current() || gen != loadGen) return@guarded
                        if (actualCurrent.isNotEmpty()) {
                            settleCurrentTerm(source, cache, actualCurrent)
                        }
                        mergeTermNames(source, cache)
                        checkSessionGuard()
                        val termCode = viewing.ifEmpty { actualCurrent.ifEmpty { fallbackTerm } }
                        if (viewing.isEmpty() && termCode.isNotEmpty()) {
                            withContext(Dispatchers.Main.immediate) {
                                if (current() && gen == loadGen && selectedTermCode.isEmpty()) selectTerm(termCode)
                            }
                        }
                        val apiCourses = try {
                            fetchSchedule(source, termCode, userInitiated = true).courses
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Log.w(TAG, "refreshSchedule getSchedule failed", e)
                            // 手动刷新失败也要说一声，不然下拉转一圈什么都没发生
                            // 只说发起刷新的那个学期；已经标了缓存的（含空课表的缓存）保持标着
                            if (current() && gen == loadGen && selectedTermCode == termCode) {
                                if (courses.isNotEmpty()) showingStaleData = true
                                send(ScheduleEvent.Message(FriendlyError.of(e, ScheduleStrings.current.actionRefreshSchedule)))
                            }
                            return@guarded
                        }
                        ScheduleCache.courseWriteMutex.withLock {
                            if (!current() || gen != loadGen) return@withLock
                            val start = ScheduleCache.readStartDate(cache, termCode)
                            val holidays = holidayDates.ifEmpty { host.holidays.peekCached(cache) }
                            val optimized = ScheduleCache.filterByHolidays(apiCourses, start, holidays)
                            ScheduleCache.writeRawCourses(cache, termCode, apiCourses)
                            ScheduleCache.writeOptimizedCourses(cache, termCode, optimized)
                            withContext(Dispatchers.Main.immediate) {
                                if (current() && gen == loadGen && selectedTermCode == termCode) {
                                    courses = optimized
                                    scheduleShown = true
                                    showingStaleData = false
                                    teachingSyncRevision++
                                    host.onScheduleSynced()
                                }
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "refreshSchedule failed", e)
                if (current() && gen == loadGen) errorMessage = FriendlyError.of(e, ScheduleStrings.current.actionRefreshSchedule)
            } finally {
                if (gen == loadGen) isRefreshingFromNetwork = false
            }
        }
    }

    fun refreshExams() {
        val source = activeSource ?: return
        val term = selectedTermCode
        if (term.isEmpty() || examsRefreshing) return
        examsRefreshing = true
        val gen = loadGen
        val cache = this.cache
        val ownsResult = captureScheduleSession()
        viewModelScope.launch {
            try {
                val fresh = withContext(host.io) {
                    withSessionGuard(ownsResult) { source.examSchedule(term) }
                }
                if (!ownsResult()) return@launch
                // 切学期只影响上屏，考试仍写入原始学期的缓存。
                ScheduleCache.writeExams(cache, term, fresh)
                if (gen == loadGen && selectedTermCode == term) {
                    exams = fresh
                    if (currentTermCode.isEmpty() || term == currentTermCode) host.onScheduleSynced()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!ownsResult()) return@launch
                if (e is SessionExpiredFailure) eventChannel.send(ScheduleEvent.AuthExpired)
                else eventChannel.send(ScheduleEvent.Message(FriendlyError.of(e, ScheduleStrings.current.actionRefreshExams)))
            } finally {
                examsRefreshing = false
            }
        }
    }

    // ── 教材 ──

    /**
     * 学期栏需要教材、还没加载过时拉一次。[requireApi] 为 true 时等教务会话就绪再拉（会话晚到会随 [source] 变化补上）；
     * 用户点进学期栏时传 false，没登录就直接给出「尚未登录」的提示。
     */
    fun ensureTextbooks(requireApi: Boolean = true) {
        if (requireApi && activeSource == null) return
        if (textbooksLoaded || textbooksLoading || selectedTermCode.isEmpty()) return
        textbooksError = null
        loadTextbooks(selectedTermCode)
    }

    /** 课程详情面板顺带取教材：没人在等，失败不抢导航。 */
    fun requestTextbooksInBackground() {
        if (!textbooksLoaded && selectedTermCode.isNotEmpty()) loadTextbooks(selectedTermCode, background = true)
    }

    fun reloadTextbooks() {
        if (selectedTermCode.isNotEmpty()) loadTextbooks(selectedTermCode)
    }

    /**
     * [background] 说的是有没有人在等结果：true 时不占页面加载态、不写教材页的提示条，
     * 登录过期也不弹回登录——用户只是点开了一门课。两条路径都先上缓存。
     */
    private fun loadTextbooks(termCode: String, background: Boolean = false) {
        val jw = activeSource
        val blocked = when {
            jw == null -> ScheduleStrings.current.errNotLoggedInJwxt
            // 学号是空白就不取数 —— 除非这一端的教材接口本来就不要学号（serve 契约的
            // `/api/jwxt/textbooks` 由服务端从会话里取，见 `JwxtScheduleSource.textbooksWithoutStudentId`）
            studentId.isBlank() && !jw.textbooksWithoutStudentId -> ScheduleStrings.current.errNoStudentId
            else -> null
        }
        if (jw == null || blocked != null) {
            if (background) textbooksBackgroundError = blocked else textbooksError = blocked
            return
        }
        if (background) {
            // 面板反复开合会一直打这个请求，后台这条防重入
            if (textbooksRefreshing) return
            textbooksRefreshing = true
            textbooksBackgroundError = null
        } else {
            if (textbooksLoaded) textbooksRefreshing = true else textbooksLoading = true
            textbooksError = null
        }
        val cache = this.cache
        val requestedStudent = studentId
        val current = captureScheduleSession()
        viewModelScope.launch {
            try {
                withContext(host.io) {
                    withSessionGuard(current) {
                        ScheduleCache.readTextbooks(cache, termCode, Long.MAX_VALUE)?.let { cached ->
                            textbooks = cached.sortedBy { if (it.hasSubstantiveTextbook) 0 else 1 }
                            textbooksLoaded = true
                        }
                        // 有教材的在前
                        val fresh = jw.textbooks(requestedStudent, termCode).sortedBy { if (it.hasSubstantiveTextbook) 0 else 1 }
                        // 请求期间换了账号：结果属于上一个人，不上屏也不写缓存
                        checkSessionGuard()
                        textbooks = fresh
                        ScheduleCache.writeTextbooks(cache, termCode, fresh)
                    }
                }
                if (!current()) return@launch
                textbooksLoaded = true
                if (background) textbooksBackgroundError = null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure) {
                    if (background) textbooksBackgroundError = ScheduleStrings.current.errTextbookAuthExpired
                    else eventChannel.send(ScheduleEvent.AuthExpired)
                } else {
                    Log.e(TAG, "loadTextbooks failed background=$background", e)
                    val msg = FriendlyError.of(e, ScheduleStrings.current.actionQueryTextbooks)
                    if (background) textbooksBackgroundError = msg else textbooksError = msg
                }
            } finally {
                textbooksLoading = false
                textbooksRefreshing = false
            }
        }
    }

    // ── 学期 ──

    /** 添加日程前要有学期：还没拿到时按当前学期 / 学期表 / 日期推一个，推不出返回 false。 */
    fun ensureTermForAdd(): Boolean {
        if (selectedTermCode.isNotEmpty()) return true
        val fallback = currentTermCode.ifEmpty { termList.firstOrNull() ?: XjtuTime.expectedTermCode().orEmpty() }
        if (fallback.isEmpty()) return false
        selectedTermCode = fallback
        return true
    }

    fun switchTerm(newTermCode: String, byUser: Boolean = true) {
        if (newTermCode == selectedTermCode) return
        if (byUser) userPickedTerm = true
        loadJob?.cancel()
        initialLoadPending = false
        val gen = ++loadGen
        selectTerm(newTermCode)
        ScheduleCache.writeLastTerm(cache, newTermCode)
        showingStaleData = false
        errorMessage = null
        isLoading = false
        isRefreshingFromNetwork = false
        isSwitching = true
        val source = activeSource
        val current = captureScheduleSession()
        loadJob = viewModelScope.launch {
            try {
                withContext(host.io) { withSessionGuard(current) { loadTerm(source, newTermCode) } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!current()) return@launch
                onLoadFailed(e, ScheduleStrings.current.actionSwitchTerm)
            } finally {
                if (gen == loadGen) {
                    isSwitching = false
                    if (current()) {
                        teachingSyncRevision++
                        host.onScheduleSynced()
                    }
                }
            }
        }
    }

    private suspend fun loadTerm(source: JwxtScheduleSource?, term: String) {
        val cache = this.cache
        val hasCachedCourses = paintCache(term)
        if (source == null) {
            withContext(Dispatchers.Main.immediate) {
                checkSessionGuard()
                showOfflineSchedule(hasCachedCourses)
            }
            return
        }
        if (ScheduleCache.isSealed(cache, term, host.rememberCourseNames)) return
        try {
            var freshCourses: List<CourseItem>? = null
            var freshExams: List<ExamItem>? = null
            try {
                freshCourses = fetchSchedule(source, term, userInitiated = true).courses
                freshExams = source.examSchedule(term)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is SessionExpiredFailure || (freshCourses == null && !hasCachedCourses)) throw e
                Log.w(TAG, "Partial schedule for $term, keeping cached entries", e)
            }
            val start = try {
                source.termStartDate(term)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val refreshedHolidays = if (freshCourses == null) emptyMap() else try {
                host.holidays.refresh(cache, force = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyMap()
            }
            val freshWeeks = start?.let { source.termWeeksOf(term) }
            ScheduleCache.courseWriteMutex.withLock {
                checkSessionGuard()
                val holidays = refreshedHolidays.ifEmpty { holidayDates }
                if (start != null) ScheduleCache.writeStartDate(cache, term, start, freshWeeks)
                val cachedStart = ScheduleCache.readStartDate(cache, term)
                val effectiveStart = start ?: cachedStart
                val cachedRaw = if (freshCourses == null && cachedStart != null && cachedStart == effectiveStart && holidays.isNotEmpty()) {
                    ScheduleCache.readRawCourses(cache, term, Long.MAX_VALUE)
                } else null
                val optimized = (freshCourses ?: cachedRaw)?.let { raw ->
                    val filtered = ScheduleCache.filterByHolidays(raw, effectiveStart, holidays)
                    if (freshCourses == null) {
                        if (!persistFilteredCourses(cache, term, filtered)) return@let null
                    } else {
                        ScheduleCache.writeRawCourses(cache, term, raw)
                        ScheduleCache.writeOptimizedCourses(cache, term, filtered)
                    }
                    filtered
                }
                if (freshExams != null) ScheduleCache.writeExams(cache, term, freshExams)
                withContext(Dispatchers.Main.immediate) {
                    checkSessionGuard()
                    if (optimized != null) {
                        courses = optimized
                        scheduleShown = true
                    }
                    if (freshCourses == null) {
                        showingStaleData = true
                        send(ScheduleEvent.Message(ScheduleStrings.current.msgNetworkCachedShort))
                    }
                    if (freshExams != null) exams = freshExams
                    holidayDates = holidays
                    if (freshWeeks != null) termWeeks = freshWeeks
                    effectiveStart?.let(::applyTermStart)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!hasCachedCourses && e is SessionExpiredFailure) throw e
            withContext(Dispatchers.Main.immediate) {
                if (hasCachedCourses) {
                    showingStaleData = true
                    send(ScheduleEvent.Message(ScheduleStrings.current.msgNetworkCachedShort))
                } else {
                    errorMessage = ScheduleStrings.current.errTermNoCachePrefix(FriendlyError.of(e, ScheduleStrings.current.actionLoadSchedule))
                }
            }
        }
    }

    // ── 自定义日程 ──
    //
    // 冲突只在周次、星期、时间都重叠时才算，交给用户选：替换 / 都保留 / 取消

    fun saveCustomCourses(entities: List<CustomCourse>) {
        if (entities.isEmpty()) return
        viewModelScope.launch {
            val account = accountId
            val courses = entities.map { if (it.accountId.isBlank()) it.copy(accountId = account) else it }
            val batchOverlaps = CustomCourseConflicts.withinBatch(courses)
            if (batchOverlaps.isEmpty()) {
                commitCustomCourses(PendingCustomCourseSave(courses, emptyList(), batchOverlaps), replaceExisting = false)
            } else {
                val saved = host.customCourses.getByTerm(account, courses.first().termCode)
                pendingSave = PendingCustomCourseSave(courses, savedConflicts(courses, saved), batchOverlaps)
            }
        }
    }

    private fun savedConflicts(courses: List<CustomCourse>, saved: List<CustomCourse>): List<CustomCourse> =
        saved.filter { other ->
            courses.any { course ->
                course.id != other.id && CustomCourseConflicts.conflicts(
                    course.toCourseItem(), other.toCourseItem(), sameTerm = course.termCode == other.termCode,
                )
            }
        }

    internal fun commitCustomCourses(submission: PendingCustomCourseSave, replaceExisting: Boolean) {
        pendingSave = null
        viewModelScope.launch {
            val (courses, confirmed) = submission
            val first = courses.first()
            val replacing = if (replaceExisting) confirmed else emptyList()
            val updatedConflicts = try {
                host.customCourses.saveTogether(courses, replacing) { current ->
                    val conflicts = savedConflicts(courses, current)
                    conflicts.takeUnless { confirmed.toSet() == it.toSet() }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                eventChannel.send(ScheduleEvent.Message(FriendlyError.of(e, ScheduleStrings.current.actionSaveCustom)))
                return@launch
            }
            if (updatedConflicts != null) {
                // 和已存日程的冲突这期间没了：直接存。本批内部的重叠（overlaps）走到这里时用户已经确认过，不再弹一次
                if (updatedConflicts.isEmpty()) {
                    commitCustomCourses(submission.copy(savedConflicts = emptyList()), replaceExisting = false)
                } else {
                    pendingSave = submission.copy(savedConflicts = updatedConflicts)
                }
                return@launch
            }
            if (first.id == 0L) addScheduleDraft = CustomCourseDraft()
            customCourses = host.customCourses.getByTerm(accountId, selectedTermCode)
            host.onScheduleSynced()
            val strings = ScheduleStrings.current
            val verb = when {
                courses.size > 1 -> strings.msgAddedMultiSlots(courses.size.toString())
                first.id == 0L -> strings.msgAddedCustom
                else -> strings.msgUpdatedCustom
            }
            eventChannel.send(ScheduleEvent.Message(
                if (replacing.isEmpty()) verb else strings.msgReplacedSuffix(verb, replacing.joinToString(strings.weeksListSep) { it.courseName })
            ))
        }
    }

    /**
     * 屁岱排日程卡里的安排落进日程：和手动「添加日程」同一张表、同一套节次换算，只占 [date] 那一周。
     * 课和考试本来就在课表里，不经这里。
     */
    fun addPlanItems(date: LocalDate, items: List<PlanItem>) {
        if (items.isEmpty()) return
        viewModelScope.launch {
            val start = startOfTerm
            val term = selectedTermCode
            val weeks = editableWeeks()
            val week = start?.let { TermWeeks.weekOf(it, date) }
            if (start == null || term.isEmpty() || week == null || week !in 1..weeks) {
                eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.msgDayNotInTerm))
                return@launch
            }
            val account = accountId
            val summer = XjtuTime.isSummerTime(date.monthNumber)
            items.forEach { item ->
                val startSection = kotlin.math.floor(XjtuTime.sectionScaleOf(item.startMinute, summer)).toInt().coerceIn(1, MAX_SECTIONS)
                val endSection = (kotlin.math.ceil(XjtuTime.sectionScaleOf(item.endMinute, summer)).toInt() - 1).coerceIn(startSection, MAX_SECTIONS)
                host.customCourses.insert(CustomCourse(
                    accountId = account,
                    courseName = item.title,
                    location = item.place,
                    weekBits = (1..weeks).joinToString("") { if (it == week) "1" else "0" },
                    dayOfWeek = date.dayOfWeek.ordinal + 1,
                    startSection = startSection,
                    endSection = endSection,
                    startMinuteOfDay = item.startMinute,
                    endMinuteOfDay = item.endMinute,
                    termCode = term,
                    note = encodeAgendaNote(item.note),
                ))
            }
            customCourses = host.customCourses.getByTerm(account, term)
            host.onScheduleSynced()
            eventChannel.send(ScheduleEvent.Message(
                if (items.size == 1) ScheduleStrings.current.msgAddedPlanSingle(items[0].title) else ScheduleStrings.current.msgAddedPlanMulti(items.size.toString())
            ))
        }
    }

    fun deleteCustomCourse(entity: CustomCourse) {
        viewModelScope.launch {
            host.customCourses.delete(entity)
            customCourses = host.customCourses.getByTerm(accountId, selectedTermCode)
            host.onScheduleSynced()
            eventChannel.send(ScheduleEvent.Message(ScheduleStrings.current.msgDeletedCustom(entity.courseName)))
        }
    }

    private companion object {
        const val TAG = "ScheduleViewModel"
        const val STALE_MS = 30 * 60_000L
        /** 系统日历显示多少天：今天 + 「接下来」的 7 天。 */
        const val SYSTEM_CALENDAR_DAYS = 8
    }
}

/** 课表之外的日程：系统日历，加上场馆订好的场地和要坐的校车。后两种读本机存着的，读不到不影响系统日历。 */
internal suspend fun ScheduleHost.outsideEvents(from: Instant, to: Instant): List<SystemCalendarEvent> {
    val account = login.accountId.ifEmpty { null } ?: return systemCalendarEvents(from, to)
    val venues = try {
        VenueOrderCache.readForReminder(SavedPages(cache(account)), account)?.value.orEmpty()
            .bookings().map { it.toCalendarEvent() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    val buses = BusTrips.between(account, from.toLocalDateTime(CampusTimeZone).date, to.toLocalDateTime(CampusTimeZone).date)
    val own = (venues + buses.mapNotNull { it.toCalendarEvent() }).filter { it.end > from && it.begin < to }
    return if (own.isEmpty()) systemCalendarEvents(from, to) else (systemCalendarEvents(from, to) + own).sortedBy { it.begin }
}

/** 判断「同一条日程」：不看主键和创建时刻。 */
private fun CustomCourse.entryKey(): CustomCourse = copy(id = 0, createdAt = 0)
