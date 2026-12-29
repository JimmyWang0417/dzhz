package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.serialization.json.JsonPrimitive
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.IO
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.concurrent.Volatile

private const val TAG = "HolidayApi"
private const val CACHE_KEY = ScheduleCache.HOLIDAY_KEY

/** 全国节假日（免费公开接口：主源 shuyz 的 holidayAPI.json，后备 NateScarlet/holiday-cn）。 */
internal class HolidayCalendar(private val get: suspend (String) -> String?) : HolidaySource {
    override fun peekCached(cache: ScheduleCacheStore) = cached(cache)

    override suspend fun refresh(cache: ScheduleCacheStore, force: Boolean) =
        getHolidayDates(cache, force)

    // 内存缓存，和它取到的时刻
    @Volatile private var cachedHolidays: Map<LocalDate, String>? = null
    @Volatile private var cachedAtMs = 0L

    private companion object {
        /** 缓存多久之后后台重取：国务院的节假日安排会新增（每年 11 月前后公布下一年）。 */
        private const val FRESH_MS = 7L * 24 * 60 * 60 * 1000
        /** 到了年底还没有下一年数据时，最多隔这么久重取一次（公布前天天取也取不到，别每次进页都打网络）。 */
        private const val NEXT_YEAR_RETRY_MS = 24L * 60 * 60 * 1000
        /** 联网失败后隔多久再试。 */
        private const val RETRY_AFTER_FAILURE_MS = 60L * 60 * 1000
    }

    /**
     * 缓存还新鲜吗：取到不满 [FRESH_MS]；11 月起还要已经有下一年的数据，没有的话一天重取一次。
     */
    private fun isFresh(holidays: Map<LocalDate, String>, ageMs: Long): Boolean {
        if (ageMs > FRESH_MS) return false
        val today = todayOnCampus()
        val needsNextYear = today.monthNumber >= 11 && holidays.keys.none { it.year == today.year + 1 }
        return !(needsNextYear && ageMs > NEXT_YEAR_RETRY_MS)
    }

    private fun ageMs(cache: ScheduleCacheStore?): Long =
        if (cachedAtMs > 0) Clock.System.now().toEpochMilliseconds() - cachedAtMs
        else cache?.ageMsOfJson(CACHE_KEY) ?: Long.MAX_VALUE

    /** 只读内存/磁盘，不访问网络。课表首屏不能被节假日接口拖住。 */
    fun cached(cache: ScheduleCacheStore? = null): Map<LocalDate, String> {
        cachedHolidays?.let { return it }
        cache?.readJson(CACHE_KEY, Long.MAX_VALUE)?.let { cachedJson ->
            parseCachedHolidays(cachedJson)?.let { holidays ->
                cachedHolidays = holidays
                Log.d(TAG, "Loaded holidays from disk cache: ${holidays.size} days")
                return holidays
            }
        }
        return emptyMap()
    }

    suspend fun getHolidayDates(
        cache: ScheduleCacheStore? = null,
        forceRefresh: Boolean = false
    ): Map<LocalDate, String> = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            val cached = cached(cache)
            // 缓存过期或缺下一年才联网；联网失败下面会退回这份缓存
            if (cached.isNotEmpty() && isFresh(cached, ageMs(cache))) return@withContext cached
        }
        val holidays = fetchRemoteHolidays()
        com.xjtu.toolbox.auth.checkSessionGuard()
        if (holidays.isNotEmpty()) {
            storeHolidays(cache, holidays)
            return@withContext holidays
        }
        fallbackCachedHolidays(cache)
    }

    private suspend fun fetchRemoteHolidays(): Map<LocalDate, String> {
        val holidays = mutableMapOf<LocalDate, String>()
        try {
            fetchPrimaryHolidays(holidays)
            Log.d(TAG, "Fetched holidays from primary API: ${holidays.size} days")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Primary holiday API failed, trying fallback...", e)
            fetchFallbackHolidays(holidays)
        }
        return holidays
    }

    private suspend fun fetchPrimaryHolidays(holidays: MutableMap<LocalDate, String>) {
        com.xjtu.toolbox.auth.checkSessionGuard()
        // 尝试主接口：china-holiday-calender
        val jsonStr = checkNotNull(get("https://www.shuyz.com/githubfiles/china-holiday-calender/master/holidayAPI.json"))
        val years = jsonStr.safeParseJsonObject().requireObj("Years")
        years.keys.forEach { yearStr ->
            years.requireArr(yearStr).forEach { ev -> recordHolidayRange(ev.jsonObject, holidays) }
        }
    }

    private fun recordHolidayRange(obj: JsonObject, holidays: MutableMap<LocalDate, String>) {
        val name = obj.get("Name").stringValue
        var curr = LocalDate.parse(obj.get("StartDate").stringValue)
        val endDate = LocalDate.parse(obj.get("EndDate").stringValue)
        while (curr <= endDate) {
            holidays[curr] = name
            curr = curr.plus(1, DateTimeUnit.DAY)
        }
    }

    private suspend fun fetchFallbackHolidays(holidays: MutableMap<LocalDate, String>) {
        try {
            // 后备接口：holiday-cn
            val currentYear = todayOnCampus().year
            for (y in listOf(currentYear, currentYear + 1)) {
                fetchFallbackYear(y, holidays)
            }
            Log.d(TAG, "Fetched holidays from fallback API: ${holidays.size} days")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Both holiday APIs failed", e)
        }
    }

    private suspend fun fetchFallbackYear(year: Int, holidays: MutableMap<LocalDate, String>) {
        try {
            com.xjtu.toolbox.auth.checkSessionGuard()
            val jsonStr = get("https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/$year.json") ?: return
            val days = jsonStr.safeParseJsonObject().requireArr("days")
            days.forEach { dayItem -> recordFallbackDay(dayItem.jsonObject, holidays) }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.e(TAG, "Fallback API failed for year $year", e)
        }
    }

    private fun recordFallbackDay(dObj: JsonObject, holidays: MutableMap<LocalDate, String>) {
        if (!dObj.get("isOffDay").booleanValue) return
        val nameObj = dObj.get("name")
        val name = if (nameObj != null && !nameObj.isNull) nameObj.stringValue else SharedDataStrings.current.holidayDefaultName
        holidays[LocalDate.parse(dObj.get("date").stringValue)] = name
    }

    private fun storeHolidays(cache: ScheduleCacheStore?, holidays: Map<LocalDate, String>) {
        cachedHolidays = holidays
        cachedAtMs = Clock.System.now().toEpochMilliseconds()
        cache?.writeJson(CACHE_KEY, serializeHolidays(holidays))
    }

    private fun fallbackCachedHolidays(cache: ScheduleCacheStore?): Map<LocalDate, String> {
        // 取不到（断网、两个源都挂）：退回旧缓存，一小时内不再重试，免得每次进页都卡一下网络
        val retryLater = Clock.System.now().toEpochMilliseconds() - FRESH_MS + RETRY_AFTER_FAILURE_MS
        cachedHolidays?.let {
            cachedAtMs = retryLater
            Log.d(TAG, "Using in-memory holiday cache after refresh failure: ${it.size} days")
            return it
        }
        cache?.readJson(CACHE_KEY, Long.MAX_VALUE)?.let { cachedJson ->
            parseCachedHolidays(cachedJson)?.let { cached ->
                cachedHolidays = cached
                cachedAtMs = retryLater
                Log.d(TAG, "Using disk holiday cache after refresh failure: ${cached.size} days")
                return cached
            }
        }
        return emptyMap()
    }

    private fun parseCachedHolidays(json: String): Map<LocalDate, String>? {
        return try {
            val root = json.safeParseJsonObject()
            root.entries.associate { (date, name) ->
                LocalDate.parse(date) to name.stringValue
            }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse cached holidays", e)
            null
        }
    }

    private fun serializeHolidays(holidays: Map<LocalDate, String>): String {
        return JsonObject(holidays.entries.associate { (date, name) -> date.toString() to JsonPrimitive(name) }).toString()
    }
}
