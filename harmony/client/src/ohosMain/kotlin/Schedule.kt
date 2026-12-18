package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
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
    override suspend fun roomSeatCount(location: String) = publicFeeds.rooms.seatCount(location)
    override val courseLinks = if (source == null || accountId.isEmpty()) null
        else mobileAccounts.courseLinks(epoch, accountId, accountType, lms, ::isCurrent)
    override val honored = setOf(
        ScheduleCapability.SHARE_FILE, ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ONLINE_CHECK,
        ScheduleCapability.DUE_HOMEWORK, ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK, ScheduleCapability.SEAT_COUNT,
    )
    override fun shareFile(content: String, fileName: String, mimeType: String): Boolean {
        if (mimeType != "text/calendar" || !captureSession()() || !scope.isActive) return false
        scope.action {
            if (captureSession()()) Host.call("shareIcs", content, fileName)
        }
        return true
    }

    private val files = PrivateScheduleStorage(accountId, ::isCurrent)
    override val customCourses = files.customCourses
    private val store = KeyValueScheduleCacheStore(FileStore(), timetable = files)

    override fun onScheduleSynced() {
        if (isCurrent()) Host.post("updateForms", "schedule")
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

    override val systemCalendarWriter = if (accountId.isEmpty()) null else PhoneCalendarWriter(::isCurrent)

    override suspend fun systemCalendarEvents(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!isCurrent()) return emptyList()
        val events = PhoneCalendar.events(from, to, CalendarSyncIds.knownNamespace(accountId))
        return if (isCurrent()) events else emptyList()
    }

    override fun systemCalendarChanges() = PhoneCalendar.changes.map { Unit }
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
        // The shared schedule flow persists the accepted course list together
        // with its selected term. A speculative request must not write it.
        return ServedSchedule(source.schedule(termCode).courses, "jwxt")
    }
}
