package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.degree
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.agent.APP_GUIDE
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentAppSettings
import com.xjtu.toolbox.agent.AgentCallSink
import com.xjtu.toolbox.agent.AgentDocumentCache
import com.xjtu.toolbox.agent.AgentMfaRequest
import com.xjtu.toolbox.agent.CalendarAgentQueries
import com.xjtu.toolbox.agent.CardAgentQuery
import com.xjtu.toolbox.agent.ChatterFacts
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.CommunityPostAgentTools
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.RoomAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.advisorContactText
import com.xjtu.toolbox.agent.agentScheduleQuery
import com.xjtu.toolbox.agent.agentTextbooksQuery
import com.xjtu.toolbox.agent.argInt
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.agent.cachedWelcomeFacts
import com.xjtu.toolbox.agent.mobileAddScheduleEvent
import com.xjtu.toolbox.agent.mobileAgentModules
import com.xjtu.toolbox.agent.readAgentActivities
import com.xjtu.toolbox.agent.readAgentAttendance
import com.xjtu.toolbox.agent.readAgentCoupons
import com.xjtu.toolbox.agent.readAgentFaculty
import com.xjtu.toolbox.agent.readAgentFitnessScore
import com.xjtu.toolbox.agent.readAgentGrades
import com.xjtu.toolbox.agent.readAgentSchoolCourses
import com.xjtu.toolbox.agent.readAgentZyxf
import com.xjtu.toolbox.agent.readAgentZyxfBytes
import com.xjtu.toolbox.agent.readAgentCurrentPage
import com.xjtu.toolbox.agent.writeAgentActivity
import com.xjtu.toolbox.agent.yellowPageAgentQuery
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.emptyroom.RoomSource
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.library.KtorLibraryHost
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.termreport.zodiacOf
import com.xjtu.toolbox.ui.components.PidaiPageContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

@Composable
internal fun BindKtorAcademicQueries(
    platform: KtorMobilePlatform,
    scope: CoroutineScope,
    settings: SettingsStore,
    refreshAppearance: () -> Unit,
    epoch: Long,
    homeAccount: Account?,
    loggedIn: Boolean,
    accountType: AccountType,
    teaching: com.xjtu.toolbox.schedule.JwxtScheduleSource,
    agent: KtorMobileAgentHandle,
    schedule: KtorScheduleHost,
    library: KtorLibraryHost,
    profileData: StateFlow<HelloProfile?>?,
    campusCard: KtorCampusCard,
    lms: LmsSource,
    foregroundLms: LmsSource,
    noticeSource: KtorNoticeSource,
    foreground: () -> Any?,
    studyHost: KtorStudyHostHandle,
    installedOn: () -> LocalDate?,
    currentRoute: () -> AppRoute,
) {
    val accounts = platform.accounts
    DisposableEffect(
        agent, schedule, library, homeAccount?.accountId, loggedIn, profileData,
        accountType, campusCard, lms, foreground, studyHost, foregroundLms,
    ) {
        if (homeAccount != null && agent.isCurrentAccount()) {
            val docReader = agent.newDocReader()
            val docCache = AgentDocumentCache()
            agent.onPidaiTasksChanged = {
                scope.launch {
                    platform.notifications.syncPidaiDeferredSchedule(homeAccount.accountId, agent::isCurrentAccount)
                }
            }
            agent.termWeekProvider = {
                runCatching { ScheduleCache.currentWeek(schedule.screenCache) }.getOrNull()
            }
            agent.loginKeyValue = "$loggedIn|${homeAccount.accountId}"
            agent.mfaSource = accounts.mfa.activeMfaRequest.let { mfaFlow ->
                flow {
                    mfaFlow.collect { req -> emit(req?.let { AgentMfaRequest(it.siteName) }) }
                }
            }
            val agentLocate: suspend () -> Pair<Double, Double>? = {
                if (!agent.isCurrentAccount()) null
                else platform.foregroundFix(500)?.takeIf { agent.isCurrentAccount() }
            }
            val appSettings = AgentAppSettings(
                settings, accountType, refreshAppearance,
                networkChanged = { scope.platformAction(platform) { accounts.applyNetworkMode() } },
            )
            val lmsQueries = LmsAgentQueries(
                lms, schedule.screenCache,
                storedDues = { LmsDeadlineCache.load(homeAccount.accountId) },
                readAttachment = { name, bytes, args ->
                    val doc = docReader.read(
                        name = name,
                        bytes = bytes,
                        pages = args.argStr("pages"),
                        mode = args.argStr("mode") ?: "auto",
                        textOffset = args.argInt("text_offset") ?: 0,
                        query = args.argStr("query"),
                    )
                    doc.text to doc.images
                },
            )
            val lmsSaveQueries = LmsAgentQueries(
                foregroundLms, schedule.screenCache,
                storedDues = { LmsDeadlineCache.load(homeAccount.accountId) },
            )
            agent.academicQueries = AcademicQueries(
                modules = mobileAgentModules(
                    schedule.publicFeeds.bus,
                    accounts.degree(epoch, teaching, schedule.screenCache, interactive = false),
                    homeAccount.accountId, agent::isCurrentAccount,
                    locate = agentLocate,
                    venue = { accounts.venues(epoch, platform::decodeCampusText) },
                    isVenueLoginFailure = { platform.isExpiredError(it) || it is AuthExpiredException },
                ) + CommunityPostAgentTools,
                appGuide = { APP_GUIDE },
                advisor = { advisorContactText(profileData?.value) },
                publicProfile = { if (agent.isCurrentAccount()) profileData?.value else null },
                cachedStudentInfo = {
                    accounts.withIdentityLock {
                        val owner = homeAccount.accountId
                        if (!agent.isCurrentAccount() || !accounts.ownsSession(epoch, owner)) {
                            throw StaleSessionOperation()
                        }
                        if (owner.isBlank() || owner == DEMO_ACCOUNT_ID) null
                        else StudentInfoCache.cachedPublic(
                            KeyValueScheduleCacheStore(StudentInfoCache.publicStore(owner)),
                        )
                    }
                },
                todoAccount = homeAccount.accountId,
                allowTodoWrite = true,
                memory = agent.memory(),
                settings = { args ->
                    accounts.withIdentityLock {
                        if (!agent.isCurrentAccount()) throw StaleSessionOperation()
                        appSettings.query(args)
                    }
                },
                calendarSharing = platform.calendar.supportsAgentCalendar,
                schedule = { name, args ->
                    schedule.agentScheduleQuery(
                        name = name,
                        args = args,
                        foreground = foreground,
                        calendarPreferences = platform.calendar.preferences,
                        calendarVersion = { platform.calendar.changes.value },
                        calendarReadScope = platform.calendar::readScope,
                        readCalendarEvents = schedule::systemCalendarEvents,
                    )
                },
                addScheduleEvent = { args ->
                    mobileAddScheduleEvent(
                        args = args,
                        accountId = homeAccount.accountId,
                        cache = schedule.screenCache,
                        customCourses = schedule.customCourses,
                        current = agent::isCurrentAccount,
                        ensureSchedule = {
                            val currentTerm = ScheduleCache.readCurrentTerm(schedule.screenCache)
                            if (currentTerm == null || ScheduleCache.readStartDate(schedule.screenCache, currentTerm) == null) {
                                val api = schedule.source
                                if (api != null && schedule.isOnline() && agent.isCurrentAccount()) {
                                    try {
                                        ensureScheduleCache(
                                            schedule.screenCache, api, term = null, studentId = homeAccount.accountId,
                                            isCurrent = agent::isCurrentAccount,
                                            fetchCourses = { schedule.fetchSchedule(api, it, userInitiated = false).courses },
                                            holidays = { schedule.holidays.peekCached(schedule.screenCache) },
                                        )
                                    } catch (e: Exception) {
                                        if (e is CancellationException || e is AccountSwitchedFailure) throw e
                                    }
                                }
                            }
                            null
                        },
                        onAdded = schedule::onScheduleSynced,
                    )
                },
                readCurrentPage = { args ->
                    readAgentCurrentPage(
                        args,
                        imageDataUri = agent::imageDataUri,
                        captureScreenshot = {
                            val entry = PidaiPageContext.current()
                            val allowed = (entry?.screenshotAllowed() ?: true) && currentRoute() !is AppRoute.Accounts
                            if (!allowed || !agent.isCurrentAccount()) null else platform.capturePageSnapshot(privacyBlocked = false)
                        },
                    )
                },
                saveFile = { args ->
                    if (!agent.isCurrentAccount()) throw StaleSessionOperation()
                    when (args.argStr("source")) {
                        "zyxf" -> {
                            val id = args.argInt("file_id")?.takeIf { it > 0 }
                            if (id == null) {
                                ToolReply.missing("file_id")
                            } else {
                                try {
                                    val ref = studyHost.saveZyxfFile(id)
                                    if (ref != null) "ok: saved; file_id: $id; where: 我的 → 下载管理" // l10n-ignore — 小岱工具和上下文协议
                                    else ToolReply.failed("save_file", "download")
                                } catch (e: Exception) {
                                    if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
                                    ToolReply.failed("save_file", "download")
                                }
                            }
                        }
                        "lms" -> lmsSaveQueries.saveAttachment(args, foregroundLms::saveDownload)
                        else -> ToolReply.badValue("source", "zyxf/lms")
                    }
                },
                grades = { term -> readAgentGrades(accounts, epoch, term) },
                calendar = { args ->
                    withContext(Dispatchers.IO) {
                        CalendarAgentQueries(schedule.screenCache, schedule.publicFeeds.calendar).query(args)
                    }
                },
                textbooks = schedule::agentTextbooksQuery,
                notices = com.xjtu.toolbox.agent.AgentNoticeQueries(
                    schedule.screenCache,
                    { com.xjtu.toolbox.agent.AgentNoticeQueries.profileSources(accountType, profileData?.value) },
                    { sites, deadline -> noticeSource.mergedWithin(sites, 1, deadline) },
                    noticeSource::search,
                )::query,
                liveRoomStatus = RoomSource.LIVE in schedule.roomTools.availableSources,
                hasRoomLocation = true,
                rooms = { args ->
                    RoomAgentQueries.query(
                        schedule.roomTools, args,
                        preferredCampus = agent.memory().all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() }, // l10n-ignore — 小岱工具和上下文协议
                        profileCampus = profileData?.value?.campusName,
                        here = agentLocate,
                        reasonOf = { FriendlyError.of(it, "查询") }, // l10n-ignore — 小岱工具和上下文协议
                    )
                },
                yellowPage = { query, category, limit ->
                    yellowPageAgentQuery(schedule.publicFeeds.yellowPage, query, category, limit)
                },
                schoolCourses = { args -> readAgentSchoolCourses(accounts, epoch, homeAccount.accountId, args) },
                attendance = { limit -> readAgentAttendance(accounts, epoch, homeAccount.accountId, schedule.screenCache, limit) },
                fitness = { year -> readAgentFitnessScore(accounts, epoch, homeAccount.accountId, year) },
                coupons = { status -> readAgentCoupons(accounts, epoch, homeAccount.accountId, schedule.screenCache, status) },
                switchLibraryCampus = true,
                library = { args ->
                    library.agentAvailabilityWithCampusSwitch(
                        args,
                        preferredCampus = agent.memory().all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() }, // l10n-ignore — 小岱工具和上下文协议
                    )
                },
                card = { days, detail ->
                    CardAgentQuery.query(
                        campusCard.homeSource(), schedule.screenCache, days, detail, agent::isCurrentAccount,
                    )
                },
                activity = { args -> readAgentActivities(accounts, epoch, homeAccount.accountId, args) },
                activityWrite = { action, id ->
                    writeAgentActivity(accounts, epoch, homeAccount.accountId, action, id, isCurrent = agent::isCurrentAccount)
                },
                materials = ::readAgentZyxf,
                readZyxfFile = { args ->
                    val fileId = args.argInt("file_id")?.takeIf { it > 0 }
                        ?: return@AcademicQueries ScheduleAgentResult(ToolReply.missing("file_id"))
                    val loaded = docCache.getOrLoad("zyxf:$fileId") {
                        readAgentZyxfBytes(fileId)?.let { (name, bytes) ->
                            AgentDocumentCache.Document(name, bytes)
                        }
                    } ?: return@AcademicQueries ScheduleAgentResult(ToolReply.failed("read_zyxf_file", "download_or_too_large"))
                    val doc = docReader.read(
                        name = loaded.name,
                        bytes = loaded.bytes,
                        pages = args.argStr("pages"),
                        mode = args.argStr("mode") ?: "auto",
                        textOffset = args.argInt("text_offset") ?: 0,
                        query = args.argStr("query"),
                    )
                    if (doc.images.isNotEmpty()) {
                        currentCoroutineContext()[AgentCallSink]?.images?.addAll(doc.images)
                    }
                    ScheduleAgentResult(doc.text)
                },
                canReadFiles = true,
                faculty = ::readAgentFaculty,
                lms = lmsQueries::query,
                canReadLmsAttachments = true,
                welcome = { now ->
                    val p = profileData?.value?.takeIf { agent.isCurrentAccount() }
                    val chatterProfile = p?.let { info ->
                        fun date(raw: String) = raw.take(10).takeIf { it.length == 10 }
                            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                        val birth = date(info.birthdate)
                        val stage = if (info.grade in 1990..2100 && info.schoolingLen in 1..10) {
                            val year = now.date.year - info.grade + if (now.date.month.ordinal + 1 >= 9) 1 else 0
                            ChatterFacts.Stage(year, info.schoolingLen, graduate = info.academyName.isBlank())
                        } else null
                        ChatterFactsLoader.Profile(
                            birthday = birth,
                            zodiac = birth?.let { zodiacOf(it.month.ordinal + 1, it.dayOfMonth) },
                            stage = stage,
                            enrolledOn = date(info.enterSchoolDate),
                        )
                    }
                    cachedWelcomeFacts(
                        now, agent.accountId, schedule.screenCache, schedule.customCourses,
                        schedule.holidays, agent::isCurrentAccount,
                        installedOn = installedOn(),
                        profile = chatterProfile,
                    )
                },
            )
        }
        onDispose {
            agent.academicQueries = null
            agent.termWeekProvider = null
            agent.loginKeyValue = ""
            agent.mfaSource = null
        }
    }
}
