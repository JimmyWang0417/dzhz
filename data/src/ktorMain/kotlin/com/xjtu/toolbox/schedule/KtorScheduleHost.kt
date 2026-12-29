package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.emptyroom.directRoomPage
import com.xjtu.toolbox.emptyroom.sessionRooms
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.KtorLmsExpired
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.mobile.publicHomeFeeds
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.social.FriendTimetables
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive

internal class KtorScheduleHost(
    private val accounts: KtorAccounts,
    override val source: JwxtScheduleSource?,
    private val publicRequest: suspend (String, String?) -> String,
    private val scope: CoroutineScope,
    private val epoch: Long,
    override val accountId: String,
    accountType: AccountType,
    lms: LmsSource,
    private val online: () -> Boolean,
    private val noticesSummary: suspend (PublicHomeCards, () -> Boolean) -> HomeStat?,
    private val onShareIcs: suspend (content: String, fileName: String, enqueueWith: ((() -> Unit) -> Unit)?) -> Boolean,
    private val onScheduleChanged: () -> Unit,
    override val systemCalendarOpener: SystemCalendarOpener? = null,
    override val systemCalendarWriter: SystemCalendarWriter? = null,
    private val readSystemCalendarEvents: suspend (Instant, Instant, () -> Boolean) -> List<SystemCalendarEvent> = { _, _, _ -> emptyList() },
    private val systemCalendarChangeFlow: () -> Flow<Unit> = { emptyFlow() },
    private val onSystemCalendarMutated: () -> Unit = {},
    private val visitExtraCaches: suspend (accountId: String, clear: Boolean, isCurrent: () -> Boolean) -> Long = { _, _, _ -> 0L },
    private val enrollYearOf: (epoch: Long, accountId: String) -> Int? = { _, _ -> null },
    private val expired: () -> Nothing = { throw KtorLmsExpired() },
) : MobileScheduleHost, ScheduleSession, ScheduleLogin {
    override val studentId = accountId
    override fun enrollYear() = enrollYearOf(epoch, accountId)
    override val hasCredentials get() = isLoggedIn
    override val friendTimetables = FriendTimetables.forAccount(accountId, ::isCurrent)
    override val session get() = this
    override val login get() = this
    override val holidays = HolidayCalendar { url -> publicRequest(url, null) }
    internal val publicFeeds by lazy {
        publicHomeFeeds(screenCache, publicRequest) { cards ->
            noticesSummary(cards, ::isCurrent)
        }
    }
    private val sessionRooms = if (source != null && accountId.isNotBlank() && accountId != DEMO_ACCOUNT_ID)
        accounts.sessionRooms(epoch, accountId) else null
    val roomPage by lazy {
        val page = sessionRooms?.source(publicFeeds.rooms, interactive = true) ?: return@lazy publicFeeds.rooms
        accounts.directRoomPage(page, epoch, accountId)
    }
    val roomTools by lazy { sessionRooms?.source(publicFeeds.rooms, interactive = false) ?: publicFeeds.rooms }

    override suspend fun roomSeatCount(location: String) = publicFeeds.rooms.seatCount(location)
    override val courseLinks = if (source == null || accountId.isEmpty()) null
    else accounts.courseLinks(epoch, accountId, accountType, lms, ::isCurrent)
    override val honored = setOf(
        ScheduleCapability.SHARE_FILE, ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ONLINE_CHECK,
        ScheduleCapability.DUE_HOMEWORK, ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK, ScheduleCapability.SEAT_COUNT,
        ScheduleCapability.SCHEDULE_CHANGE_BUBBLE,
    )

    override suspend fun shareFile(
        content: String, fileName: String, mimeType: String, current: () -> Boolean,
    ): Boolean {
        if (mimeType != "text/calendar" || !current()) return false
        return onShareIcs(content, fileName) { enqueue ->
            accounts.withIdentityLock { if (isCurrent() && current()) enqueue() }
        }
    }

    private val files = PrivateScheduleStorage(accountId, ::isCurrent)
    override val customCourses = files.customCourses
    private val store = KeyValueScheduleCacheStore(FileStore(), timetable = files)

    override fun changeEvents(termCode: String): List<ScheduleChangeEvent> {
        if (!isLoggedIn) return emptyList()
        return MobileScheduleRouter.changeEvents(termCode, accountId).takeIf { isCurrent() }.orEmpty()
    }

    override fun onScheduleSynced() {
        if (isCurrent()) onScheduleChanged()
    }

    override fun postScheduleChange(message: String, owner: String?) {
        accounts.withIdentityLock {
            if (isLoggedIn && !owner.isNullOrBlank() && owner == accountId) {
                InboxStore.post(OwnInbox.scheduleChange(message), owner)
            }
        }
    }

    override fun isOnline(): Boolean = online()

    private fun isCurrent(): Boolean {
        val identity = accounts.state.value
        if (!scope.isActive || AccountContext.switchEpoch != epoch || !identity.ready || identity.unavailable) return false
        return if (accountId.isEmpty()) identity.active == null && AccountContext.activeAccountId == null
        else accounts.ownsSession(epoch, accountId)
    }

    override fun captureSession(): () -> Boolean = ::isCurrent

    override suspend fun dueHomeworks(accountId: String): List<LmsDue> {
        if (accountId != this.accountId || !isLoggedIn) return emptyList()
        return LmsDeadlineCache.load(accountId).takeIf { isCurrent() }.orEmpty()
    }

    override suspend fun systemCalendarEvents(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!isCurrent()) return emptyList()
        val events = readSystemCalendarEvents(from, to, ::isCurrent)
        return if (isCurrent()) events else emptyList()
    }

    override fun systemCalendarChanges() = systemCalendarChangeFlow()

    override fun onSystemCalendarChanged() {
        if (isCurrent()) onSystemCalendarMutated()
    }

    internal suspend fun visitCache(clear: Boolean): Long {
        if (!isCurrent()) throw CancellationException(DataStrings.current.authAccountSwitched)
        val extra = visitExtraCaches(accountId, clear, ::isCurrent)
        return store.visitCache(clear) + extra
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
        if (!isLoggedIn) expired()
        return if (userInitiated) accounts.timetable(epoch, interactive = true) else source ?: expired()
    }

    override suspend fun reAuthenticate(userInitiated: Boolean): JwxtScheduleSource {
        if (!isLoggedIn) expired()
        val bound = accounts.timetable(epoch, interactive = userInitiated)
        bound.currentTerm()
        return bound
    }

    override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean): ServedSchedule =
        accounts.fetchSchedule(epoch, source, termCode, userInitiated, ::isCurrent)
}
