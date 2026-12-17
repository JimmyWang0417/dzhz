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
    private val epoch: Long, override val accountId: String,
) : ScheduleHost, ScheduleSession, ScheduleLogin, HolidaySource {
    override val studentId = accountId
    override val hasCredentials get() = isLoggedIn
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
    override fun captureSession(): () -> Boolean = {
        AccountContext.switchEpoch == epoch && AccountContext.activeAccountId.orEmpty() == accountId
    }
    internal val cacheRevision get() = memory.revision
    override val isLoggedIn get() = source != null && accountId.isNotEmpty() && captureSession()()
    // A composition can still be retiring when the worker advances the account epoch.
    // Keep its store private to that owner and never look up the next account here.
    internal val screenCache: ScheduleCacheStore get() = memory

    override fun cache(accountId: String?): ScheduleCacheStore {
        check(captureSession()() && accountId.orEmpty() == this.accountId)
        return memory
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
