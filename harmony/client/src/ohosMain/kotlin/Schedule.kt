package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.map
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*
import kotlin.time.Instant

internal class PhoneScheduleHost(
    override val source: Teaching?, private val transport: Transport, private val scope: CoroutineScope,
    private val epoch: Long, override val accountId: String,
    accountType: com.xjtu.toolbox.auth.AccountType, lms: com.xjtu.toolbox.lms.LmsSource,
) : MobileScheduleHost, ScheduleSession, ScheduleLogin, HolidaySource {
    override val studentId = accountId
    override val hasCredentials get() = isLoggedIn
    override val rememberCourseNames = false
    override val friendTimetables = null
    override val session get() = this
    override val login get() = this
    override val holidays get() = this
    override val courseLinks = if (source == null || accountId.isEmpty()) null
        else mobileAccounts.courseLinks(epoch, accountId, accountType, lms, ::isCurrent)
    override val honored = setOf(
        ScheduleCapability.SHARE_FILE, ScheduleCapability.CUSTOM_COURSE_EDIT, ScheduleCapability.ONLINE_CHECK,
        ScheduleCapability.ATTENDANCE, ScheduleCapability.LMS_LINK,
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

    override fun isOnline(): Boolean = defaultNetworkOnline() != false

    private fun isCurrent(): Boolean {
        val identity = mobileAccounts.state.value
        if (!scope.isActive || AccountContext.switchEpoch != epoch || !identity.ready || identity.unavailable) return false
        return if (accountId.isEmpty()) identity.active == null && AccountContext.activeAccountId == null
            else mobileAccounts.ownsSession(epoch, accountId)
    }

    override fun captureSession(): () -> Boolean = ::isCurrent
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

    override suspend fun ensureLogin(userInitiated: Boolean): Teaching {
        if (!isLoggedIn) throw Expired()
        return if (userInitiated) Teaching(campusTransport(epoch, interactive = true)) else source ?: throw Expired()
    }
    override suspend fun reAuthenticate(userInitiated: Boolean): Teaching {
        val bound = ensureLogin(userInitiated)
        bound.currentTerm()
        return ensureLogin(userInitiated)
    }
    override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean): ServedSchedule {
        // The shared schedule flow persists the accepted course list together
        // with its selected term. A speculative request must not write it.
        return ServedSchedule(source.schedule(termCode).courses, "jwxt")
    }
    override fun peekCached(cache: ScheduleCacheStore) =
        cache.readStaleAs<Map<String, String>>("days")?.mapKeys { LocalDate.parse(it.key) }.orEmpty()

    override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean): Map<LocalDate, String> {
        if (!force && peekCached(cache).isNotEmpty()) return peekCached(cache)
        val url = "https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/${todayOnCampus().year}.json"
        val rows = Json.parseToJsonElement(transport.request(url, null)).jsonObject.getValue("days").jsonArray
        val days = rows.map { it.jsonObject }.filter { it.getValue("isOffDay").jsonPrimitive.boolean }
            .associate { it.getValue("date").jsonPrimitive.content to it.getValue("name").jsonPrimitive.content }
        cache.writeAs("days", days)
        return peekCached(cache)
    }
}
