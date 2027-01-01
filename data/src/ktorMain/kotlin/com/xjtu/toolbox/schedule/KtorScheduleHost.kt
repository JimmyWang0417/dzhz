package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.courseLinks
import com.xjtu.toolbox.account.emptyRooms
import com.xjtu.toolbox.account.fetchSchedule
import com.xjtu.toolbox.account.reminderLmsTodos
import com.xjtu.toolbox.account.siteChannel
import com.xjtu.toolbox.account.timetable
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.mobile.publicHomeFeeds
import com.xjtu.toolbox.mobile.GuestKeyValueStore
import com.xjtu.toolbox.social.FriendTimetables
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Ktor/HarmonyOS 真实账号的日程宿主（适配 `origin/dev` 的 `ScheduleHost`）。 */
internal class KtorScheduleHost(
    private val accounts: KtorAccounts,
    override val source: JwxtScheduleSource?,
    private val publicRequest: suspend (String, String?) -> String,
    private val scope: CoroutineScope,
    private val epoch: Long,
    override val accountId: String,
    accountType: AccountType,
    lms: LmsSource? = null,
    private val online: () -> Boolean,
    private val noticesSummary: suspend (PublicHomeCards, () -> Boolean) -> HomeStat?,
    private val onShareIcs: suspend (content: String, fileName: String, enqueueWith: ((() -> Unit) -> Unit)?) -> Boolean,
    private val onScheduleChanged: () -> Unit,
    override val systemCalendarWriter: SystemCalendarWriter? = null,
    private val onOpenSystemCalendar: (SystemCalendarEvent) -> Boolean = { false },
    private val readSystemCalendarEvents: suspend (Instant, Instant, () -> Boolean) -> List<SystemCalendarEvent> = { _, _, _ -> emptyList() },
    private val systemCalendarChangeFlow: () -> Flow<Unit> = { emptyFlow() },
    private val onSystemCalendarMutated: () -> Unit = {},
    private val visitExtraCaches: suspend (accountId: String, clear: Boolean, isCurrent: () -> Boolean) -> Long = { _, _, _ -> 0L },
    private val enrollYearOf: (epoch: Long, accountId: String) -> Int? = { _, _ -> null },
    private val expired: () -> Nothing = { throw IllegalStateException(DataStrings.current.ktorSessionExpired) },
) : ScheduleHost, ScheduleSession, ScheduleLogin {
    override val studentId: String = accountId
    override fun enrollYear(): Int? = enrollYearOf(epoch, accountId)
    override val hasCredentials: Boolean get() = isLoggedIn
    override val attendanceBadgeEnabled: Boolean get() = com.xjtu.toolbox.settings.SettingsStore().scheduleAttendanceBadge
    override val openWeekViewByDefault: Boolean get() = com.xjtu.toolbox.settings.SettingsStore().scheduleOpenWeekView
    override val friendTimetables: FriendTimetables = FriendTimetables.forAccount(accountId, ::isCurrent)
    override val session: ScheduleSession get() = this
    override val login: ScheduleLogin get() = this
    override val holidays: HolidaySource = HolidayCalendar { url -> publicRequest(url, null) }

    internal val publicFeeds by lazy {
        publicHomeFeeds(screenCache, publicRequest) { cards ->
            noticesSummary(cards, ::isCurrent)
        }
    }

    val roomPage by lazy {
        if (source == null || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) publicFeeds.rooms
        else accounts.emptyRooms(epoch, publicFeeds.rooms, interactive = true)
    }
    val roomTools get() = if (source == null || accountId.isBlank() || accountId == DEMO_ACCOUNT_ID) {
        publicFeeds.rooms
    } else accounts.emptyRooms(epoch, publicFeeds.rooms, interactive = false)

    override suspend fun roomSeatCount(location: String): Int? = publicFeeds.rooms.seatCount(location)

    override val courseLinks: CourseLinkAccess? = if (source == null || accountId.isEmpty() || lms == null) null
    else accounts.courseLinks(epoch, accountId)

    override val honored: Set<ScheduleCapability> = setOf(
        ScheduleCapability.SHARE_FILE,
        ScheduleCapability.CUSTOM_COURSE_EDIT,
        ScheduleCapability.ONLINE_CHECK,
        ScheduleCapability.DUE_HOMEWORK,
        ScheduleCapability.ATTENDANCE,
        ScheduleCapability.LMS_LINK,
        ScheduleCapability.SEAT_COUNT,
        ScheduleCapability.WIDGET_REFRESH,
        ScheduleCapability.HOME_SIGNALS,
        ScheduleCapability.SCHEDULE_CHANGE_BUBBLE,
    )

    override fun shareFile(content: String, fileName: String, mimeType: String): Boolean {
        if (mimeType != "text/calendar" || !isCurrent()) return false
        scope.launch {
            onShareIcs(content, fileName) { enqueue ->
                accounts.withIdentityLock { if (isCurrent()) enqueue() }
            }
        }
        return true
    }

    private val files = if (accountId.isEmpty()) null else PrivateScheduleStorage(accountId, ::isCurrent)
    override val customCourses: CustomCourseStore = files?.customCourses
        ?: KeyValueCustomCourseStore(GuestKeyValueStore(), ownerAccountId = "")
    private val store = KeyValueScheduleCacheStore(files?.cacheStore() ?: GuestKeyValueStore())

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
        if (!scope.isActive || com.xjtu.toolbox.account.AccountContext.switchEpoch != epoch || !identity.ready || identity.unavailable) {
            return false
        }
        return if (accountId.isEmpty()) identity.active == null && com.xjtu.toolbox.account.AccountContext.activeAccountId == null
        else accounts.ownsSession(epoch, accountId)
    }

    override fun captureSession(): () -> Boolean = ::isCurrent

    override suspend fun dueHomeworks(accountId: String): List<LmsDue> {
        if (accountId != this.accountId || accountId == DEMO_ACCOUNT_ID || !isLoggedIn) return emptyList()
        LmsDueCollector.refreshIfStale(
            account = accountId,
            todos = { accounts.withAccount(epoch) { it.reminderLmsTodos() } },
            allowed = { isCurrent() && isOnline() && accounts.canRefreshSilently(epoch, accountId) },
            publish = { write -> accounts.withIdentityLock { if (isCurrent()) write() } },
            isCurrent = ::isCurrent,
        )
        if (!isCurrent()) return emptyList()
        return LmsDueStore.load(accountId).takeIf { isCurrent() }.orEmpty()
    }

    override suspend fun systemCalendarEvents(from: Instant, to: Instant): List<SystemCalendarEvent> {
        if (!isCurrent()) return emptyList()
        val events = readSystemCalendarEvents(from, to, ::isCurrent)
        return if (isCurrent()) events else emptyList()
    }

    override fun systemCalendarChanges(): Flow<Unit> = systemCalendarChangeFlow()

    override fun openSystemCalendar(event: SystemCalendarEvent): Boolean = onOpenSystemCalendar(event)

    override fun onSystemCalendarChanged() {
        if (isCurrent()) onSystemCalendarMutated()
    }

    internal suspend fun visitCache(clear: Boolean): Long {
        if (!isCurrent()) throw CancellationException(DataStrings.current.ktorAccountSwitched)
        val extra = visitExtraCaches(accountId, clear, ::isCurrent)
        return (files?.visitCachedEntries(clear) ?: 0L) + extra
    }

    override val isLoggedIn: Boolean get() = source != null && accountId.isNotEmpty() && captureSession()()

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
        val site = accounts.siteChannel(epoch, LoginType.JWXT, interactive = userInitiated)
        site.ensureLogin(force = true, userInitiated = userInitiated, silent = !userInitiated)
        if (!isCurrent()) throw CancellationException(DataStrings.current.ktorAccountSwitched)
        return JwxtScheduleApi(site)
    }

    override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean): ServedSchedule =
        accounts.fetchSchedule(epoch, source, termCode, userInitiated, ::isCurrent)
}
