package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.ktorFitnessSource
import com.xjtu.toolbox.account.schoolCourses
import com.xjtu.toolbox.account.siteChannel
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.zyxf.ZyxfAgentQuery
import com.xjtu.toolbox.zyxf.ZyxfTransfer
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** 仅复用首页同一静默考勤源，不接页面的预约、签到或通知回调。 */
internal suspend fun readAgentAttendance(
    accounts: KtorAccounts, epoch: Long, accountId: String, cache: ScheduleCacheStore, limit: Int,
): ScheduleAgentResult = AttendanceAgentQuery.query(
    AppAttendanceSource(accounts.siteChannel(epoch, LoginType.ATTENDANCE, interactive = false)),
    cache, limit,
) { accounts.ownsSession(epoch, accountId) }

internal suspend fun readAgentCoupons(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    cache: ScheduleCacheStore,
    status: String?,
): String = withContext(Dispatchers.IO) {
    CouponAgentQuery.read(
        status, cache,
        query = accounts.coupons(epoch, interactive = false)::queryCoupons,
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}

internal suspend fun readAgentFaculty(args: JsonObject): String =
    FacultyAgentQuery.query(args) { request, count ->
        val transport = FacultyKtor(ktorCampusPublicClient.engine)
        try {
            FacultyDirectSource(transport).searchAll(request, count)
        } finally {
            transport.close()
        }
    }

internal suspend fun readAgentFitnessScore(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    year: String?,
): String = withContext(Dispatchers.IO) {
    fitnessAgentQuery(
        ktorFitnessSource(accounts, epoch, interactive = false),
        year,
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}

internal suspend fun readAgentSchoolCourses(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    args: JsonObject,
): String = withContext(Dispatchers.IO) {
    SchoolCourseAgentQuery.search(
        args,
        open = { accounts.schoolCourses(epoch, interactive = false) },
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}

internal suspend fun KtorScheduleHost.agentScheduleQuery(
    name: String,
    args: JsonObject,
    foreground: () -> Any?,
    calendarPreferences: com.xjtu.toolbox.schedule.SystemCalendarPreferences,
    calendarVersion: () -> Long,
    calendarReadScope: suspend () -> String?,
    readCalendarEvents: suspend (Instant, Instant) -> List<SystemCalendarEvent>,
): ScheduleAgentResult = withContext(Dispatchers.IO) {
    val current = captureSession()
    val calendar = ReviewedCalendarNote(
        calendarPreferences, current, foreground, calendarVersion,
        calendarReadScope, readCalendarEvents,
    ) { term -> customCourses.getByTerm(accountId, term) }
    val result = ScheduleAgentQueries(
        systemCalendarNote = calendar::read,
        cache = screenCache,
        custom = { term -> customCourses.getByTerm(accountId, term) },
        readHolidays = { holidays.peekCached(screenCache) },
        changes = { term -> MobileScheduleRouter.changeEvents(term, accountId) },
        lmsLinks = { cachedScheduleLmsLinks(screenCache, accountId, current, loadDues = com.xjtu.toolbox.lms.LmsDueStore::load) },
        nextTermNote = { day ->
            if (current() && isOnline()) CalendarAgentQueries(screenCache, publicFeeds.calendar).nextTermNote(day)
            else ""
        },
        loadMissing = { term ->
            val api = source ?: throw StaleSessionOperation()
            if (!current()) throw StaleSessionOperation()
            if (isOnline()) {
                try {
                    ensureScheduleCache(
                        screenCache, api, term, studentId = accountId, isCurrent = current,
                        fetchCourses = { fetchSchedule(api, it, userInitiated = false).courses },
                        holidays = { holidays.peekCached(screenCache) },
                    )
                } catch (e: Exception) {
                    if (e is CancellationException || e is AccountSwitchedFailure) throw e
                }
            }
            if (!current()) throw StaleSessionOperation()
            null
        },
    ).query(name, args, examSource = source, isOnline = ::isOnline) { isLoggedIn && current() }
    calendar.protect(result)
}

internal suspend fun KtorScheduleHost.agentTextbooksQuery(course: String?, term: String?): ScheduleAgentResult =
    withContext(Dispatchers.IO) {
        val current = captureSession()
        ScheduleAgentResult(
            TextbookAgentQuery.load(
                course, term, screenCache, studentId,
                source = { source },
                isCurrent = { current() && isLoggedIn },
                online = isOnline(),
            ),
        )
    }

internal suspend fun readAgentZyxf(args: JsonObject): ScheduleAgentResult = withContext(Dispatchers.IO) {
    ZyxfAgentQuery(ZyxfTransfer(ktorCampusPublicClient)).query(args, canSave = true)
}

internal suspend fun readAgentZyxfBytes(fileId: Int, maxBytes: Long = 24L * 1024 * 1024): Pair<String, ByteArray>? =
    withContext(Dispatchers.IO) {
        if (fileId <= 0) return@withContext null
        try {
            val transfer = ZyxfTransfer(ktorCampusPublicClient)
            val buffer = ArrayList<ByteArray>()
            var total = 0L
            val meta = transfer.download(fileId) { chunk ->
                total += chunk.size
                check(total <= maxBytes) { "file_too_large" }
                buffer += chunk.copyOf()
            }
            val merged = ByteArray(total.toInt())
            var offset = 0
            for (part in buffer) {
                part.copyInto(merged, offset)
                offset += part.size
            }
            meta.name to merged
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
