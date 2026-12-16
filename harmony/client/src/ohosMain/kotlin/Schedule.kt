package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

internal class PhoneScheduleHost(
    override val source: Teaching?, private val transport: Transport, private val scope: CoroutineScope,
) : ScheduleHost, ScheduleSession, ScheduleLogin, HolidaySource {
    private val epoch = AccountContext.switchEpoch
    override val accountId = if (source == null) "" else AccountContext.activeAccountId.orEmpty()
    override val studentId = ""
    override val hasCredentials = false
    override val rememberCourseNames = false
    override val friendTimetables = null
    override val session get() = this
    override val login get() = this
    override val holidays get() = this
    override val courseLinks = null
    override val honored = setOf(ScheduleCapability.SHARE_FILE, ScheduleCapability.CUSTOM_COURSE_EDIT)
    override fun shareFile(content: String, fileName: String, mimeType: String): Boolean {
        if (mimeType != "text/calendar" || !captureSession()() || !scope.isActive) return false
        scope.action {
            if (captureSession()()) Host.call("shareIcs", content, fileName)
        }
        return true
    }

    override val customCourses = KeyValueCustomCourseStore(FileStore())
    private val memory = KeyValueScheduleCacheStore(FileStore())
    override fun captureSession(): () -> Boolean = { AccountContext.switchEpoch == epoch }
    override val isLoggedIn get() = source != null && accountId.isNotEmpty() && captureSession()()
    override fun cache(accountId: String?): ScheduleCacheStore {
        check(captureSession()() && accountId.orEmpty() == this.accountId)
        return memory
    }

    override suspend fun ensureLogin(userInitiated: Boolean): Teaching {
        if (!isLoggedIn) throw Expired()
        return source ?: throw Expired()
    }
    override suspend fun reAuthenticate(userInitiated: Boolean): Teaching {
        // Recheck the bound session. A new browser login must go through PhoneApp
        // so credentials cannot change underneath a live schedule cache.
        val bound = ensureLogin(userInitiated)
        bound.currentTerm()
        return ensureLogin(userInitiated)
    }
    override suspend fun fetchSchedule(source: JwxtScheduleSource, termCode: String, userInitiated: Boolean): ServedSchedule {
        val result = source.schedule(termCode)
        val cache = cache(accountId)
        ScheduleCache.writeRawCourses(cache, termCode, result.courses)
        cache.writeAs("changes_$termCode", result.changes)
        return ServedSchedule(result.courses, "jwxt")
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
