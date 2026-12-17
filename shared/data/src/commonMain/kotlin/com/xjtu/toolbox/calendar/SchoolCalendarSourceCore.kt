package com.xjtu.toolbox.calendar

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val CALENDAR_URL = "https://workflow.xjtu.edu.cn/selectpage/site/calendar/getData"
private const val KEY_BODY = "terms_body"

/** 公开校历只缓存正式接口的有效学期。旧版缓存只在新键缺失时读取。 */
class SchoolCalendarSourceCore(
    private val url: String = CALENDAR_URL,
    private val store: () -> KeyValueStore = { keyValueStore("school_calendar") },
    private val legacyBody: () -> String? = { null },
    private val get: suspend (String) -> String,
) : SchoolCalendarSource {
    override suspend fun terms(): List<SchoolTerm> = withContext(Dispatchers.Default) {
        val body = get(url)
        val terms = parseUpstreamSchoolCalendar(body)
        currentCoroutineContext().ensureActive()
        if (terms.isNotEmpty() && url == CALENDAR_URL) {
            cacheOrNull { store().putString(KEY_BODY, body) }
        }
        terms
    }

    override suspend fun cachedTerms(): List<SchoolTerm>? = withContext(Dispatchers.Default) {
        if (url != CALENDAR_URL) return@withContext null
        cacheOrNull {
            (store().getString(KEY_BODY) ?: legacyBody())
                ?.let(::parseUpstreamSchoolCalendar)?.takeIf { it.isNotEmpty() }
        }
    }

    private inline fun <T> cacheOrNull(block: () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }
}
