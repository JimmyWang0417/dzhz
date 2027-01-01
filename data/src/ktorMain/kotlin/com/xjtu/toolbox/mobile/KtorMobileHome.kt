package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.account.cachedOnCampusForPlugin
import com.xjtu.toolbox.account.checkins
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.judge
import com.xjtu.toolbox.account.paymentCode
import com.xjtu.toolbox.account.ktorFitnessSource
import com.xjtu.toolbox.account.reminderLmsTodos
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.DiscussionQuery
import com.xjtu.toolbox.community.DiscussionSort
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.data.SiteUsageStore
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.homeStats
import com.xjtu.toolbox.demo.nextUp
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.home.ConsumeHomeRefresh
import com.xjtu.toolbox.home.EXAM_KEY
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeCards
import com.xjtu.toolbox.home.HomeChannelBadge
import com.xjtu.toolbox.home.HomeGlanceItem
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeInboxSummary
import com.xjtu.toolbox.home.HomeLine
import com.xjtu.toolbox.home.HomeNextUp
import com.xjtu.toolbox.home.HomeQuickRoutes
import com.xjtu.toolbox.home.HomeScheduleStats
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeStatusLine
import com.xjtu.toolbox.home.HomeWeatherDay
import com.xjtu.toolbox.home.KtorHomeSources
import com.xjtu.toolbox.home.MobileHomeCardCache
import com.xjtu.toolbox.home.MobileHomeRefresh
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.home.MobileHomeSummary
import com.xjtu.toolbox.home.MobileHomeTab
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.home.fitnessHomeStat
import com.xjtu.toolbox.home.homeConnectionStatus
import com.xjtu.toolbox.home.homeGlances
import com.xjtu.toolbox.home.mobileQuickRoutes
import com.xjtu.toolbox.home.withSavedSummaries
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryLastSeat
import com.xjtu.toolbox.lms.loadLmsHome
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.HomeTabFrame
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.homeServices
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.weekCalendar
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.minus
import kotlin.time.Clock

@Composable
internal fun KtorHomeScreen(
    context: KtorPageContext,
    frame: HomeTabFrame,
    login: SiteLoginHost,
    openProfile: () -> Unit,
) {
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val now = rememberCampusNow()
    val state = remember(workspace) { KtorHomeState(ktorSettings.pinnedQuickRoutes) }
    val revision by KtorSignals.scheduleRevision.collectAsState()
    val homeRefreshRevision by KtorSignals.homeRefreshRevision.collectAsState()
    val pluginRevision by KtorPluginsSignal.state.collectAsState()
    val plugins = rememberKtorPlugins(context)
    LaunchedEffect(plugins, pluginRevision) { plugins.host.refresh() }
    val pluginServices = plugins.host.homeServices()
    val demo = workspace.demo
    val loggedIn = workspace.isLoggedIn
    val accountState by workspace.accounts.state.collectAsState()
    val profileFlow = remember(workspace, loggedIn) {
        if (demo != null || !loggedIn) null
        else workspace.accounts.profileFor(workspace.epoch, workspace.accountId)
    }
    val profile = profileFlow?.collectAsState()?.value
    val fullName = demo?.student?.name
        ?: profile?.name?.takeIf { it.isNotBlank() }
        ?: accountState.active?.takeIf { it.accountId == workspace.accountId }?.nickname?.takeIf { it.isNotBlank() }
        ?: ""
    val demoBooking = demo?.library?.currentBooking?.collectAsState(demo.library.bookingInfo())?.value
    val cardSnapshot by workspace.card.snapshotFlow.collectAsState()
    val cardCache = remember(cardSnapshot, now.date) {
        MobileHomeCardCache.fromSnapshot(cardSnapshot, now.date)
    }
    var onCampus by remember(workspace) {
        mutableStateOf(
            if (demo != null || !loggedIn) null
            else workspace.accounts.sessionFor(workspace.epoch, workspace.accountId)?.cachedOnCampusForPlugin(),
        )
    }
    LaunchedEffect(workspace, loggedIn, revision) {
        if (demo != null || !loggedIn) {
            onCampus = null
            return@LaunchedEffect
        }
        val online = workspace.platform.isOnline()
        if (online == false) {
            onCampus = null
            return@LaunchedEffect
        }
        val detected = withContext(Dispatchers.Default) {
            runCatching {
                workspace.accounts.sessionFor(workspace.epoch, workspace.accountId)
                    ?.isOnCampus(ktorSettings.networkMode, online)
            }.getOrNull()
        }
        if (workspace.isCurrent()) onCampus = detected
    }
    var calendarRevision by remember(workspace) { mutableIntStateOf(0) }
    LaunchedEffect(workspace, loggedIn) {
        if (demo != null || !loggedIn) return@LaunchedEffect
        workspace.schedule.systemCalendarChanges().collect { calendarRevision++ }
    }
    val inboxVersion = InboxStore.version
    val inboxSummary = remember(workspace, loggedIn, demo, inboxVersion, now.hour, now.minute) {
        if (!loggedIn || demo != null) null
        else HomeCards.inboxSummary(InboxStore.snapshot(), Clock.System.now().toEpochMilliseconds())
            .takeUnless { it.isEmpty }
    }
    val visible = LocalPageVisible.current
    val usageStore = remember { SiteUsageStore() }
    var usageRevision by remember { mutableIntStateOf(0) }
    val usageQuick = remember(workspace, demo, visible.value, usageRevision) {
        if (demo != null) HomeQuickRoutes.FALLBACK_KEYS
        else (usageStore.topSites(16).filter { it in HomeQuickRoutes.CANDIDATE_KEYS } + HomeQuickRoutes.FALLBACK_KEYS)
            .distinct()
    }

    LaunchedEffect(workspace, loggedIn, revision, calendarRevision, demo?.scheduleRevision, demoBooking, now) {
        state.show(withContext(Dispatchers.Default) { readKtorHome(workspace, now) })
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (demo == null) {
        ConsumeHomeRefresh(requests = state.requests, onError = {}) { req ->
            state.refresh(workspace, force = req.force)
        }
    }
    LaunchedEffect(workspace, loggedIn, homeRefreshRevision) {
        if (demo != null || !loggedIn || homeRefreshRevision == 0) return@LaunchedEffect
        state.requests.request(force = false)
    }
    LaunchedEffect(workspace, loggedIn, visible, lifecycle, pluginRevision) {
        if (demo != null || !loggedIn) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { visible.value }.filter { it }.collect { state.requests.request(force = false) }
        }
    }

    val settingsOpen = remember { mutableStateOf(false) }
    val todayNow = rememberUpdatedState(now.date)
    val fullNameNow = rememberUpdatedState(fullName)
    val pluginServicesNow = rememberUpdatedState(pluginServices)
    val inboxNow = rememberUpdatedState(inboxSummary)
    val cardCacheNow = rememberUpdatedState(cardCache)
    val onCampusNow = rememberUpdatedState(onCampus)
    val usageQuickNow = rememberUpdatedState(usageQuick)
    val loginNow = rememberUpdatedState(login)
    val openProfileNow = rememberUpdatedState(openProfile)
    val openSettingsNow = rememberUpdatedState { settingsOpen.value = true }
    val host = remember(context, state, scope, usageStore) {
        KtorHomeHost(
            context = context,
            state = state,
            scope = scope,
            usageStore = usageStore,
            today = { todayNow.value },
            readFullName = { fullNameNow.value },
            pluginServices = { pluginServicesNow.value },
            inboxProvider = { inboxNow.value },
            cardCache = { cardCacheNow.value },
            onCampus = { onCampusNow.value },
            usageQuick = { usageQuickNow.value },
            login = { loginNow.value },
            onUsageRecorded = { usageRevision++ },
            openProfile = { openProfileNow.value() },
            openHomeSettings = { openSettingsNow.value() },
        )
    }
    MobileHomeTab(
        host = host,
        showSettingsSheet = settingsOpen,
        frame = frame,
    )
}

internal class KtorHomeData(
    val nextUp: HomeNextUp?,
    val scheduleMissing: Boolean,
    val weekNumber: Int,
    val stats: Map<String, HomeStat>,
    val weatherDay: HomeWeatherDay? = null,
)

private suspend fun readKtorHome(workspace: KtorWorkspace, now: LocalDateTime): KtorHomeData {
    val today = now.date
    workspace.demo?.let { demo ->
        return KtorHomeData(demo.nextUp(now), false, demo.schoolCalendar.currentTerm.currentWeek(today), demo.homeStats(today))
    }
    if (!workspace.isLoggedIn) {
        return KtorHomeData(null, scheduleMissing = true, weekNumber = 0, stats = emptyMap())
    }
    val cache = workspace.cache
    val host = workspace.schedule
    val term = ScheduleCache.readCurrentTerm(cache)
    val schedule = ScheduleCache.readCurrentTermSchedule(cache, host.rememberCourseNames)
    val start = schedule?.start
    val missing = schedule == null || start == null
    val customItems = if (term == null) emptyList()
    else host.customCourses.getByTerm(workspace.accountId, term)
    val custom = customItems.map { it.toCourseItem() }
    val holidays = if (missing) emptySet() else host.holidays.peekCached(cache).keys
    val courses = schedule?.courses.orEmpty() + custom
    val calendarSlots = if (missing) emptyList() else try {
        val (calendarFrom, calendarTo) = SystemCalendarRules.queryWindow(today, 14)
        val calendarEvents = host.systemCalendarEvents(calendarFrom, calendarTo)
            .withoutSaved(customItems, start)
        val thisWeek = TermWeeks.weekOf(start, today)
        if (calendarEvents.isEmpty()) emptyList()
        else (thisWeek..thisWeek + 2).flatMap { week ->
            weekCalendar((1..7).map { TermWeeks.dateOf(start, week, it) }, week, calendarEvents).slots
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        emptyList()
    }
    return KtorHomeData(
        weatherDay = HomeWeatherDay.from(today, start, courses, holidays),
        nextUp = if (missing) null else HomeHero.find(
            courses = courses + calendarSlots,
            startOfTerm = start,
            holidayDates = holidays,
            now = now,
            route = AppRoute.Schedule,
        ),
        scheduleMissing = missing,
        weekNumber = HomeHero.weekNumber(start, today),
        stats = HomeScheduleStats.of(cache, term, today),
    )
}

private val SAVED_KTOR_STAT_ROUTES: List<AppRoute> = listOf(
    AppRoute.CampusCard,
    AppRoute.Library,
    AppRoute.JwappScore,
    AppRoute.DegreeProgress,
    AppRoute.Fitness,
    AppRoute.Coupon,
    AppRoute.Attendance,
    AppRoute.Iclassface,
    AppRoute.Lms(),
    AppRoute.Judge,
    AppRoute.Notification,
    AppRoute.EmptyRoom,
    AppRoute.Community,
    AppRoute.SchoolCalendar,
)

private suspend fun readSavedKtorStats(workspace: KtorWorkspace): Map<String, HomeStat> =
    withContext(Dispatchers.Default) {
        buildMap {
            for (route in SAVED_KTOR_STAT_ROUTES) {
                MobileHomeSummaries.read(workspace.cache, route.id)?.let { put(route.id, it) }
            }
        }
    }

@Stable
internal class KtorHomeState(pinned: List<String>?) {
    var nextUp by mutableStateOf<HomeNextUp?>(null)
    var weatherDay by mutableStateOf<HomeWeatherDay?>(null)
    var loaded by mutableStateOf(false)
    var scheduleMissing by mutableStateOf(false)
    var weekNumber by mutableIntStateOf(0)
    private var local by mutableStateOf<Map<String, HomeStat>>(emptyMap())
    private var remote by mutableStateOf<Map<String, HomeStat>>(emptyMap())
    val stats: Map<String, HomeStat> get() = remote + local
    val requests = MobileHomeRefresh()
    val pullRefreshing: Boolean get() = requests.refreshing
    private var inFlight = false
    private var lastCompletedAtMs: Long = 0L
    var pinnedQuick by mutableStateOf(pinned)

    fun show(data: KtorHomeData) {
        nextUp = data.nextUp
        weatherDay = data.weatherDay
        scheduleMissing = data.scheduleMissing
        weekNumber = data.weekNumber
        local = data.stats
        loaded = true
    }

    suspend fun refresh(workspace: KtorWorkspace, force: Boolean = false) {
        if (workspace.isDemo || !workspace.isLoggedIn || inFlight || !workspace.isCurrent()) return
        inFlight = true
        try {
            // 返回首页先展示详情页刚写入或清空的摘要，离线和冷却只限制联网取数。
            val saved = try {
                readSavedKtorStats(workspace)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (!workspace.isCurrent()) return
            if (saved != null) remote = remote.withSavedSummaries(SAVED_KTOR_STAT_ROUTES, saved)
            val library = workspace.library
            if (library?.needsHomeRefresh() == true) remote = remote - AppRoute.Library.id
            if (!force && workspace.platform.isOnline() == false) return
            val nowMs = Clock.System.now().toEpochMilliseconds()
            val coolingDown = !force && lastCompletedAtMs > 0L && nowMs - lastCompletedAtMs in 0 until SILENT_COOLDOWN_MS
            val latest = withContext(Dispatchers.Default) {
                val out = remote.toMutableMap()
                fun saveStat(route: AppRoute, stat: HomeStat?) {
                    if (!workspace.isCurrent()) return
                    if (stat == null) {
                        out.remove(route.id)
                        workspace.cache.dropJson(MobileHomeSummaries.summaryKey(route.id))
                    } else {
                        out[route.id] = stat
                        MobileHomeSummaries.push(workspace.cache, route, stat)
                    }
                }
                val sources = KtorHomeSources(
                    accounts = workspace.accounts,
                    epoch = workspace.epoch,
                    cache = workspace.cache,
                )
                if (library != null && (!coolingDown || library.needsHomeRefresh())) {
                    try {
                        library.readForHome { booking ->
                            saveStat(AppRoute.Library, sources.libraryStat(booking))
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Other home data can still be refreshed.
                    }
                }
                try {
                    // Rebuild the account's in-memory ledger on cold start. Do not persist raw
                    // transactions in an exportable preferences partition or a reusable session.
                    val cachedCard = workspace.card.homeSnapshot(workspace.accountId)
                    val today = todayOnCampus()
                    val from = today.minus(29, DateTimeUnit.DAY)
                    val due = force || workspace.card.needsHomeLedger(workspace.accountId, from, today, nowMs)
                    // A payment can change the balance during the general home cooldown.
                    if (coolingDown && (!due || cachedCard == null)) return@withContext out
                    if (due && workspace.isCurrent() &&
                        workspace.accounts.canRefreshSilently(workspace.epoch, workspace.accountId)
                    ) {
                        val source = workspace.card.homeSource()
                        if (force || cachedCard == null) {
                            val info = source.card()
                            if (workspace.isCurrent()) source.persistCard(info, workspace.accountId)
                        }
                        if (workspace.isCurrent()) {
                            try {
                                val txs = source.allTransactions(from, today, maxPages = 10)
                                if (workspace.isCurrent()) source.persistTransactions(txs, from, today, workspace.accountId)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                // Keep a valid balance and any previous complete ledger.
                            }
                        }
                    }
                    val cardSnapshot = workspace.card.homeSnapshot(workspace.accountId)
                    if (cardSnapshot != null && workspace.isCurrent()) {
                        saveStat(AppRoute.CampusCard, MobileHomeSummary.cardStat(cardSnapshot.cardInfo.balance, cardSnapshot.transactions))
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                if (coolingDown) return@withContext out
                try {
                    val stat = sources.attendanceStat()
                    if (stat != null && workspace.isCurrent()) saveStat(AppRoute.Attendance, stat)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    saveStat(AppRoute.JwappScore, sources.scores())
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    saveStat(AppRoute.DegreeProgress, sources.degree())
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    val fitness = ktorFitnessSource(workspace.accounts, workspace.epoch, interactive = false)
                    val years = orderedFitnessYears(fitness.years())
                    for (year in years.take(3)) {
                        val score = try {
                            fitness.score(year.yearNum)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            continue
                        }
                        if (score.hasResults() && workspace.isCurrent()) {
                            saveStat(AppRoute.Fitness, fitnessHomeStat(year.name, score))
                            break
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    val lms = workspace.lms
                    if (lms != null) {
                        val stat = loadLmsHome(
                            courses = lms::myCourses,
                            activities = lms::courseActivities,
                            isCurrent = workspace::isCurrent,
                            collectDeadlines = {
                                if (workspace.accounts.canRefreshSilently(workspace.epoch, workspace.accountId)) {
                                    LmsDueCollector.collect(
                                        account = workspace.accountId,
                                        todos = { workspace.accounts.withAccount(workspace.epoch) { it.reminderLmsTodos() } },
                                        publish = workspace::publishIfCurrent,
                                        isCurrent = workspace::isCurrent,
                                    )
                                }
                            },
                        )
                        saveStat(AppRoute.Lms(), stat)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    val (unfinished, finished) = workspace.accounts.judge(workspace.epoch, interactive = false).load()
                    val all = unfinished.size + finished.size
                    if (all == 0) {
                        saveStat(AppRoute.Judge, null)
                    } else if (workspace.isCurrent()) {
                        val s = DataStrings.current
                        val stat = HomeStat(
                            value = if (unfinished.isEmpty()) s.ktorHomeJudgeAllDone else s.ktorHomeJudgePendingCount(unfinished.size, all),
                            detail = if (unfinished.isEmpty()) s.ktorHomeJudgeTermDone else s.ktorHomeJudgeTotalCount(all),
                        )
                        saveStat(AppRoute.Judge, stat)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                if (workspace.accountType == AccountType.UNDERGRADUATE) {
                    try {
                        val records = workspace.accounts.checkins(workspace.epoch, interactive = false).fetchRecords(todayOnCampus())
                        if (workspace.isCurrent()) {
                            val s = DataStrings.current
                            val stat = records.firstOrNull()?.let { r ->
                                HomeStat(r.time, r.location.ifBlank { null })
                            } ?: HomeStat(s.ktorHomeIclassNoneToday, s.ktorHomeIclassNoRecord)
                            saveStat(AppRoute.Iclassface, stat)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                    }
                }
                try {
                    val couponSource = workspace.accounts.coupons(workspace.epoch, interactive = false)
                    val available = couponSource.queryCoupons(CouponFilter.AVAILABLE, pageSize = 20)
                    val usable = couponSource.queryCoupons(CouponFilter.USABLE, pageSize = 20)
                    if (workspace.isCurrent()) {
                        val pending = available.total
                        val usableCount = usable.total
                        val strings = CampusStrings.current
                        val parts = buildList {
                            if (pending > 0) add(strings.couponSummaryPending(pending))
                            if (usableCount > 0) add(strings.couponSummaryUsable(usableCount))
                        }
                        val stat = HomeStat(
                            value = parts.firstOrNull() ?: strings.couponSummaryNone,
                            detail = parts.drop(1).firstOrNull(),
                            count = pending + usableCount,
                        )
                        saveStat(AppRoute.Coupon, stat)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                val feeds = workspace.ktorSchedule?.publicFeeds
                if (feeds != null) {
                    val cards = PublicHomeCards()
                    try {
                        val stat = feeds.notices(cards)
                        if (stat != null && workspace.isCurrent()) saveStat(AppRoute.Notification, stat)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                    }
                    try {
                        val stat = cards.emptyRoom(feeds.rooms)
                        saveStat(AppRoute.EmptyRoom, stat)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                    }
                    try {
                        val stat = cards.calendar(feeds.calendar)
                        saveStat(AppRoute.SchoolCalendar, stat)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                    }
                }
                try {
                    val session = SecureGithubSession.available()
                    if (session?.login?.value != null) {
                        val page = session.repository.list(
                            CommunityRepo.OWNER,
                            CommunityRepo.NAME,
                            null,
                            DiscussionQuery(sort = DiscussionSort.CREATED),
                        ).getOrThrow()
                        val posts = page.items.sortedByDescending { it.createdAt }.take(PublicHomeCards.TILE_LINES)
                        val first = posts.firstOrNull()
                        if (first != null && workspace.isCurrent()) {
                            val s = DataStrings.current
                            val stat = HomeStat(
                                first.title,
                                s.ktorHomeCommunityLatest,
                                posts.map {
                                    HomeLine(
                                        it.title,
                                        "app:${AppRoute.CommunityPost(it.number).id}",
                                        listOfNotNull(it.author, s.ktorHomeCommunityReplies(it.comments)).joinToString(" · "),
                                        badge = "${it.comments}",
                                    )
                                },
                            )
                            saveStat(AppRoute.Community, stat)
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    workspace.reportArchives.homeStat()?.let { stat ->
                        out[AppRoute.TermReport.id] = stat
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                try {
                    val inbox = workspace.accounts.schoolInbox(
                        workspace.epoch,
                        workspace.accountId,
                        silent = true,
                        online = { workspace.platform.isOnline() != false },
                    )
                    if (workspace.isCurrent() && (force || inbox.isDue(workspace.accountId, nowMs))) {
                        inbox.refresh(workspace.accountId)
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
                out
            }
            if (workspace.isCurrent()) {
                remote = if (library?.needsHomeRefresh() == true) latest - AppRoute.Library.id else latest
                if (!coolingDown) lastCompletedAtMs = Clock.System.now().toEpochMilliseconds()
            }
        } finally {
            inFlight = false
        }
    }

    private companion object {
        const val SILENT_COOLDOWN_MS = 60_000L
    }
}

internal class KtorHomeHost(
    private val context: KtorPageContext,
    private val state: KtorHomeState,
    private val scope: CoroutineScope,
    private val usageStore: SiteUsageStore,
    private val today: () -> LocalDate,
    private val readFullName: () -> String,
    private val pluginServices: () -> List<AppService>,
    private val inboxProvider: () -> HomeInboxSummary?,
    private val cardCache: () -> MobileHomeCardCache,
    private val onCampus: () -> Boolean?,
    private val usageQuick: () -> List<String>,
    private val login: () -> SiteLoginHost,
    private val onUsageRecorded: () -> Unit,
    private val openProfile: () -> Unit,
    private val openHomeSettings: () -> Unit,
) : HomeHost {
    private val workspace get() = context.workspace
    private val demo get() = workspace.demo
    private val showQuickActions get() = ktorSettings.showQuickActions

    override val inbox: HomeInboxSummary? get() = inboxProvider()
    override val appVersion: String get() = workspace.platform.appVersion
    override val agentEnabled: Boolean get() = ktorSettings.agentEnabled
    override val translationSources: List<L10nTbdSource> get() = listOf(AttendanceStrings)

    override val honoredCards: Set<HomeCard>
        get() = if (showQuickActions) HomeCard.entries.toSet() else HomeCard.entries.toSet() - HomeCard.QUICK_ACTIONS

    override val extraServices: List<AppService> get() = pluginServices()
    override val openableRouteIds: Set<String>
        get() {
            val extras = pluginServices()
            return if (extras.isEmpty()) KTOR_OPENABLE_ROUTE_IDS
            else KTOR_OPENABLE_ROUTE_IDS + extras.map { it.route.id }
        }
    override val fitCardGroups: Boolean get() = false

    override val channelBadge: HomeChannelBadge?
        get() = if (ktorSettings.showChannelBanner && workspace.platform.appPreview) {
            HomeChannelBadge("Beta", workspace.platform.appVersion)
        } else null

    override val onChannelBadgeTap: () -> Unit
        get() = { showBriefMessage(DataStrings.current.ktorHomeBadgeSettingsTip) }

    override val quickRoutes: List<AppRoute>
        get() = if (!showQuickActions) emptyList() else {
            val pinned = state.pinnedQuick
            val openable = openableRouteIds
            val keys = pinned ?: usageQuick().filter { agentEnabled || it != AppRoute.Agent.id }
            val resolved = mobileQuickRoutes(keys, audience, pluginServices(), openable, agentEnabled)
            if (pinned == null) resolved.take(HomeQuickRoutes.MAX) else resolved
        }

    override val quickEditable: Boolean get() = showQuickActions

    override fun onQuickRoutesChange(routes: List<AppRoute>) {
        val ids = routes.map { it.id }
        state.pinnedQuick = ids
        ktorSettings.pinnedQuickRoutes = ids
    }

    override val audience: AccountType get() = workspace.accountType
    override val showsCampusWeather: Boolean get() = demo == null

    @Composable
    override fun weatherDay() = if (workspace.isLoggedIn) state.weatherDay else null

    override val fullName: String get() = readFullName()
    override val dateLabel: String
        get() = today().let { "${L10nFormat.monthDay(it)} ${L10nFormat.weekdayFull(it.dayOfWeek)}" }
    override val weekNumber: Int get() = state.weekNumber
    override val statusLine: HomeStatusLine?
        get() = if (demo == null && workspace.isLoggedIn) {
            homeConnectionStatus(
                hasNetwork = workspace.platform.isOnline() != false,
                networkMode = ktorSettings.networkMode,
                onCampus = onCampus(),
                allSitesViaWebVpn = ktorSettings.allSitesViaWebVpn,
                restoring = false,
                login = login(),
            )
        } else null
    override val studySeatAccount: String? get() = if (workspace.isLoggedIn) workspace.accountId else null
    override val bulletins: List<Bulletin> get() = if (demo == null) workspace.bulletins.launch.hero else emptyList()

    override val nextUp: HomeNextUp?
        get() = when {
            !workspace.isLoggedIn -> HomeNextUp(
                icon = HomeHero.LOGIN_ICON,
                title = DataStrings.current.ktorHomeLoginForScheduleBalance,
            )
            else -> state.nextUp ?: HomeHero.placeholder(loaded = state.loaded, scheduleMissing = state.scheduleMissing)
        }

    override val glances: List<HomeGlanceItem>
        get() = if (!workspace.isLoggedIn) emptyList() else {
            val card = cardCache()
            val balance = if (card.hasBalance) {
                card.balance
            } else {
                state.stats[AppRoute.CampusCard.id]?.value?.removePrefix("¥")?.trim()?.toFloatOrNull() ?: -1f
            }
            val dailyRate = if (card.hasBalance) card.dailyRate else -1f
            homeGlances(balance, dailyRate, state.stats[EXAM_KEY])
        }

    override val stats: Map<String, HomeStat> get() = state.stats

    override val paymentAccount: String? get() = if (workspace.isLoggedIn) workspace.accountId else null

    override suspend fun paymentCode(): String? {
        if (demo != null || !workspace.isLoggedIn || !workspace.isCurrent()) return null
        return workspace.accounts.paymentCode(workspace.epoch, interactive = false).getBarCode()
    }

    override val canPullRefresh: Boolean get() = demo == null
    override val pullRefreshing: Boolean get() = state.pullRefreshing

    override fun onPullRefresh() {
        state.requests.request(force = true)
    }

    override fun onRoute(route: AppRoute) {
        val track = demo == null && workspace.isLoggedIn && route.id.none { it == '?' || it == '/' }
        val coursesOnBar = context.tabs.bar.any { it.id == BottomTab.COURSES.name }
        if (route == AppRoute.Schedule && coursesOnBar) {
            // 直接切标签不会走 AppRouter，只有这里需要自己记一次。
            if (track) usageStore.recordSiteUse(route.id)
            context.tabs.select(BottomTab.COURSES)
        } else {
            context.open(route)
        }
        if (track) onUsageRecorded()
    }
    override fun onProfile() = openProfile()
    override fun onOpenLink(link: String) {
        if (demo != null && !link.startsWith("app:")) {
            showBriefMessage(DEMO_UNAVAILABLE)
            return
        }
        when {
            link.startsWith("app:") -> appRouteOf(link.removePrefix("app:"))?.let(::onRoute)
            link.startsWith(LibraryLastSeat.LINK_PREFIX) -> {
                LibraryLastSeat.parseLink(link)?.let(LibraryFocus::request)
                onRoute(AppRoute.Library)
            }
            link.startsWith("agent:") -> {
                workspace.openAgentPrompt(link.removePrefix("agent:"), draftOnly = true) { onRoute(AppRoute.Agent) }
            }
            link.startsWith("tel:") -> scope.launch { workspace.platform.openExternalBrowser(link) }
            else -> context.openWeb(link)
        }
    }
    override fun onBulletinTap(bulletin: Bulletin) = workspace.bulletins.launch.onHeroTap(bulletin)
    override fun onBulletinDetail(bulletin: Bulletin, source: SeamlessCardSource?) =
        context.open(AppRoute.NoticeDetail.of(bulletin))
    override fun onBulletinDismiss(bulletin: Bulletin) = workspace.bulletins.launch.dismissHero(bulletin)
    override val hasHomeSettings: Boolean get() = true
    override fun onOpenHomeSettings() = openHomeSettings()
}
