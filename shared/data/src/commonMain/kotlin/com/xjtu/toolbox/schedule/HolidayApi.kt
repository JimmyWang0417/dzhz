package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.network.HttpClients
import kotlinx.datetime.LocalDate
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** JVM transport for the shared mobile holiday calendar. */
object HolidayApi {
    private val client = HttpClients.base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .build()

    private val calendar = HolidayCalendar { url ->
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (response.isSuccessful) response.body?.string() else null
        }
    }

    fun peekCached(cache: ScheduleCacheStore? = null): Map<LocalDate, String> = calendar.cached(cache)

    suspend fun getHolidayDates(
        cache: ScheduleCacheStore? = null,
        forceRefresh: Boolean = false,
    ): Map<LocalDate, String> = calendar.getHolidayDates(cache, forceRefresh)
}
