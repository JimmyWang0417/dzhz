package com.xjtu.toolbox.schedule

import kotlinx.serialization.json.JsonPrimitive
import com.xjtu.toolbox.util.requireArr
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.network.HttpClients
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.util.todayOnCampus
import okhttp3.Request
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import java.util.concurrent.TimeUnit

private const val TAG = "HolidayApi"
private const val CACHE_KEY = "holiday_dates"

/** 全国节假日（免费公开接口：主源 shuyz 的 holidayAPI.json，后备 NateScarlet/holiday-cn）。 */
object HolidayApi {
    private val client = HttpClients.base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    // 内存缓存，和它取到的时刻
    private var cachedHolidays: Map<LocalDate, String>? = null
    private var cachedAtMs = 0L

    /** 缓存多久之后后台重取：国务院的节假日安排会新增（每年 11 月前后公布下一年）。 */
    private const val FRESH_MS = 7L * 24 * 60 * 60 * 1000
    /** 到了年底还没有下一年数据时，最多隔这么久重取一次（公布前天天取也取不到，别每次进页都打网络）。 */
    private const val NEXT_YEAR_RETRY_MS = 24L * 60 * 60 * 1000
    /** 联网失败后隔多久再试。 */
    private const val RETRY_AFTER_FAILURE_MS = 60L * 60 * 1000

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
        if (cachedAtMs > 0) System.currentTimeMillis() - cachedAtMs
        else cache?.ageMsOfJson(CACHE_KEY) ?: Long.MAX_VALUE

    /** 只读内存/磁盘，不访问网络。课表首屏不能被节假日接口拖住。 */
    fun peekCached(cache: ScheduleCacheStore? = null): Map<LocalDate, String> {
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
            val cached = peekCached(cache)
            // 缓存过期或缺下一年才联网；联网失败下面会退回这份缓存
            if (cached.isNotEmpty() && isFresh(cached, ageMs(cache))) return@withContext cached
        }
        val holidays = mutableMapOf<LocalDate, String>()
        
        try {
            com.xjtu.toolbox.auth.checkSessionGuard()
            // 尝试主接口：china-holiday-calender
            val request = Request.Builder()
                .url("https://www.shuyz.com/githubfiles/china-holiday-calender/master/holidayAPI.json")
                .build()
            val jsonStr = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) throw RuntimeException("Primary API failed")
                response.body?.string() ?: throw RuntimeException("Empty response")
            }
            val root = jsonStr.safeParseJsonObject()
            val years = root.requireObj("Years")
            
            years.keys.forEach { yearStr ->
                val yearArray = years.requireArr(yearStr)
                yearArray.forEach { ev ->
                    val obj = ev.jsonObject
                    val name = obj.get("Name").stringValue
                    val startStr = obj.get("StartDate").stringValue
                    val endStr = obj.get("EndDate").stringValue
                    val startDate = LocalDate.parse(startStr)
                    val endDate = LocalDate.parse(endStr)
                    
                    var curr = startDate
                    while (curr <= endDate) {
                        holidays[curr] = name
                        curr = curr.plus(1, DateTimeUnit.DAY)
                    }
                }
            }
            Log.d(TAG, "Fetched holidays from primary API: ${holidays.size} days")
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "Primary holiday API failed, trying fallback...", e)
            try {
                // 后备接口：holiday-cn
                val currentYear = todayOnCampus().year
                val yearsToFetch = listOf(currentYear, currentYear + 1)
                
                for (y in yearsToFetch) {
                    try {
                        com.xjtu.toolbox.auth.checkSessionGuard()
                        val request = Request.Builder()
                            .url("https://cdn.jsdelivr.net/gh/NateScarlet/holiday-cn@master/$y.json")
                            .build()
                        val jsonStr = client.newCall(request).execute().use { response ->
                            if (response.isSuccessful) response.body?.string() else null
                        } ?: continue
                        val root = jsonStr.safeParseJsonObject()
                        val days = root.requireArr("days")
                        days.forEach { dayItem ->
                            val dObj = dayItem.jsonObject
                            if (dObj.get("isOffDay").booleanValue) {
                                val dateStr = dObj.get("date").stringValue
                                val nameObj = dObj.get("name")
                                val name = if (nameObj != null && !nameObj.isNull) nameObj.stringValue else "节假日"
                                holidays[LocalDate.parse(dateStr)] = name
                            }
                        }
                    } catch (innerE: Exception) {
                        if (innerE is kotlinx.coroutines.CancellationException) throw innerE
                        Log.e(TAG, "Fallback API failed for year $y", innerE)
                    }
                }
                Log.d(TAG, "Fetched holidays from fallback API: ${holidays.size} days")
            } catch (e2: Exception) {
                if (e2 is kotlinx.coroutines.CancellationException) throw e2
                Log.e(TAG, "Both holiday APIs failed", e2)
            }
        }
        
        com.xjtu.toolbox.auth.checkSessionGuard()
        if (holidays.isNotEmpty()) {
            cachedHolidays = holidays
            cachedAtMs = System.currentTimeMillis()
            cache?.writeJson(CACHE_KEY, serializeHolidays(holidays))
            return@withContext holidays
        }

        // 取不到（断网、两个源都挂）：退回旧缓存，一小时内不再重试，免得每次进页都卡一下网络
        val retryLater = System.currentTimeMillis() - FRESH_MS + RETRY_AFTER_FAILURE_MS
        cachedHolidays?.let {
            cachedAtMs = retryLater
            Log.d(TAG, "Using in-memory holiday cache after refresh failure: ${it.size} days")
            return@withContext it
        }
        cache?.readJson(CACHE_KEY, Long.MAX_VALUE)?.let { cachedJson ->
            parseCachedHolidays(cachedJson)?.let { cached ->
                cachedHolidays = cached
                cachedAtMs = retryLater
                Log.d(TAG, "Using disk holiday cache after refresh failure: ${cached.size} days")
                return@withContext cached
            }
        }
        return@withContext emptyMap()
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
