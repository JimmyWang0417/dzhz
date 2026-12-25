package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.emptyroom.sessionRooms
import com.xjtu.toolbox.emptyroom.directRoomPage
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.schedule.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlin.time.Instant

internal class PhoneScheduleHost(
    override val source: JwxtScheduleSource?, transport: Transport, private val scope: CoroutineScope,
    private val epoch: Long, override val accountId: String,
    accountType: com.xjtu.toolbox.auth.AccountType, lms: com.xjtu.toolbox.lms.LmsSource,
    private val notifications: NoticeDelivery,
) : MobileScheduleHost, ScheduleSession, ScheduleLogin {
    override val studentId = accountId
    override fun enrollYear() = mobileAccounts.studentYearsFor(epoch, accountId)?.grade
    override val hasCredentials get() = isLoggedIn
    override val friendTimetables = com.xjtu.toolbox.social.FriendTimetables.forAccount(accountId, ::isCurrent)
    override val session get() = this
    override val login get() = this
    override val holidays = HolidayCalendar { url -> transport.request(url, null) }
    internal val publicFeeds by lazy { publicHomeFeeds(screenCache) { cards ->
        cards.notices(NoticeWatchBinding.enabled, NoticeWatchBinding::cached) {
            NoticeWatchBinding.refresh(accountId.ifEmpty { null }, ::isCurrent, notifications)
        }
    } }
    private val sessionRooms = if (source != null && accountId.isNotBlank() && accountId != com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)
        mobileAccounts.sessionRooms(epoch, accountId) else null
    val roomPage by lazy {
        val page = sessionRooms?.source(publicFeeds.rooms, interactive = true) ?: return@lazy publicFeeds.rooms
        mobileAccounts.directRoomPage(page, epoch, accountId)
    }
    val roomTools by lazy { sessionRooms?.source(publicFeeds.rooms, interactive = false) ?: publicFeeds.rooms }

    override suspend fun roomSeatCount(location: String) = publicFeeds.rooms.seatCount(location)
    override val courseLinks = if (source == null || accountId.isEmpty()) null
        else mobileAccounts.courseLinks(epoch, accountId, accountType, lms, ::isCurrent)
    override val honored = setOf(
        ScheduleCapability.SHARE_FILE, ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ONLINE_CHECK,
        ScheduleCapability.DUE_HOMEWORK, ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK, ScheduleCapability.SEAT_COUNT,
        ScheduleCapability.SCHEDULE_CHANGE_BUBBLE,
    )
    override suspend fun shareFile(
        content: String, fileName: String, mimeType: String, current: () -> Boolean,
    ): Boolean {
        if (mimeType != "text/calendar" || !current()) return false
        return Host.call("shareIcs", content, fileName, enqueueWith = { enqueue ->
            mobileAccounts.withIdentityLock { if (isCurrent() && current()) enqueue() }
        }) == "shown"
    }

    private val files = PrivateScheduleStorage(accountId, ::isCurrent)
    override val customCourses = files.customCourses
    private val store = KeyValueScheduleCacheStore(FileStore(), timetable = files)

    override fun onScheduleSynced() {
        if (isCurrent()) Host.post("updateForms", "schedule")
    }

    override fun postScheduleChange(message: String) {
        mobileAccounts.withIdentityLock {
            if (isLoggedIn) InboxStore.post(OwnInbox.scheduleChange(message), accountId)
        }
    }

    override fun isOnline(): Boolean = defaultNetworkOnline() != false

    private fun isCurrent(): Boolean {
        val identity = mobileAccounts.state.value
        if (!scope.isActive || AccountContext.switchEpoch != epoch || !identity.ready || identity.unavailable) return false
        return if (accountId.isEmpty()) identity.active == null && AccountContext.activeAccountId == null
            else mobileAccounts.ownsSession(epoch, accountId)
    }

    override fun captureSession(): () -> Boolean = ::isCurrent
    override suspend fun dueHomeworks(accountId: String): List<com.xjtu.toolbox.lms.LmsDue> {
        if (accountId != this.accountId || !isLoggedIn) return emptyList()
        return com.xjtu.toolbox.lms.LmsDeadlineCache.load(accountId).takeIf { isCurrent() }.orEmpty()
    }

    private val calendar = PhoneCalendarWriter(::isCurrent)
    override val systemCalendarOpener = SystemCalendarOpener.Exact { event -> calendar.openEvent(event) }
    override val systemCalendarWriter = calendar.takeIf { accountId.isNotEmpty() }

    override suspend fun systemCalendarEvents(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!isCurrent()) return emptyList()
        val events = PhoneCalendar.events(from, to, CalendarSyncIds.knownNamespace(accountId))
        return if (isCurrent()) events else emptyList()
    }

    override fun systemCalendarChanges() = PhoneCalendar.changes.map { Unit }
    override fun onSystemCalendarChanged() {
        if (isCurrent()) {
            PhoneCalendar.changes.value++
            Host.post("updateForms", "schedule")
        }
    }
    internal suspend fun visitCache(clear: Boolean): Long {
        val directory = appCacheDirectory()
        val owned = com.xjtu.toolbox.settings.cacheOwnerFilter(
            listOf(TEXTBOOK_PAGE_CACHE, ONLINE_PAGES), textbookPartition(accountId),
        )
        val homeBytes = mobileAccounts.withIdentityLock {
            if (!isCurrent()) throw CancellationException("账号已切换")
            com.xjtu.toolbox.home.HomeRefreshState.visitCache(accountId, clear)
        }
        val officialBytes = if (accountId.isNotBlank()) {
            if (!isCurrent()) throw CancellationException("账号已切换")
            visitOfficialServicesCache(accountId, clear)
        } else 0L
        val bytes = store.visitCache(clear) + homeBytes + officialBytes
        return bytes + com.xjtu.toolbox.settings.visitAppCache(
            directory, clear, setOf(com.xjtu.toolbox.library.LibraryPlanCache.DIRECTORY, TEXTBOOK_PAGE_CACHE),
        ) { path ->
            if (!isCurrent()) throw kotlinx.coroutines.CancellationException("账号已切换")
            owned(path) && !(path.first() == TEXTBOOK_PAGE_CACHE && path.getOrNull(1)?.startsWith(PAGE_TEMP_PREFIX) == true)
        }
    }
    internal val cacheRevision get() = store.revision
    override val isLoggedIn get() = source != null && accountId.isNotEmpty() && captureSession()()
    // A composition can still be retiring when the worker advances the account epoch.
    // Keep its store private to that owner and never look up the next account here.
    internal val screenCache: ScheduleCacheStore get() = store

    override fun cache(accountId: String?): ScheduleCacheStore {
        require(accountId.orEmpty() == this.accountId)
        return store
    }

    override suspend fun ensureLogin(userInitiated: Boolean): JwxtScheduleSource {
        if (!isLoggedIn) throw Expired()
        return if (userInitiated) mobileAccounts.timetable(epoch, interactive = true) else source ?: throw Expired()
    }
    override suspend fun reAuthenticate(userInitiated: Boolean): JwxtScheduleSource {
        if (!isLoggedIn) throw Expired()
        val bound = mobileAccounts.timetable(epoch, interactive = userInitiated)
        bound.currentTerm()
        return bound
    }
    override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean): ServedSchedule {
        return mobileAccounts.fetchSchedule(epoch, source, termCode, userInitiated, ::isCurrent)
    }
}
