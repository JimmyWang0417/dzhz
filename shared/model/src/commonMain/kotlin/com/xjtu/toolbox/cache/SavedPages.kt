package com.xjtu.toolbox.cache

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.time.Clock

/** 上次取到的一页 [value]，[at] 是取到它的时刻（毫秒）。 */
class Saved<T>(val value: T, val at: Long)

/** 演示用的假数据：不读真账号存下来的，也不往里写。 */
interface DemoData

/** 各端启动时填上按账号分开的本地缓存；没填的端每次都从头取。 */
object SavedPagesHost {
    var open: ((accountId: String?) -> ScheduleCacheStore)? = null

    /** 等页面进场的动画走完。本机的数据几十毫秒就读好了，整页内容赶在动画那半秒里排版会卡。没有这种动画的端不填。 */
    var awaitSettled: suspend () -> Unit = {}
}

/**
 * 「先显示上次的，再去更新」用的存取。
 *
 * 只存旧了也不误事的：成绩、方案、考勤、班次。座位余量、场馆空闲时段、付款码这类必须是此刻的，不存，
 * 或者读出来时把会变的那几项抹掉。
 *
 * 账号在建的时候就定下（[savedPages]）：取数途中切了账号，结果也写回原来那个账号下面。
 */
class SavedPages(
    @PublishedApi internal val store: ScheduleCacheStore,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    @PublishedApi internal val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend inline fun <reified T> read(key: String, awaitPageSettled: Boolean = true): Saved<T>? = raw(key)?.let { (json, at) ->
        // 数据格式改过、读不回来的当没有
        val saved = withContext(dispatcher) { runCatching { Saved(AppJson.decodeFromString<T>(json), at) }.getOrNull() }
        if (saved != null && awaitPageSettled) SavedPagesHost.awaitSettled()
        saved
    }

    suspend inline fun <reified T> write(key: String, value: T) = put(key, runCatching { AppJson.encodeToString(value) }.getOrNull())

    @PublishedApi internal suspend fun raw(key: String): Pair<String, Long>? = withContext(dispatcher) {
        runCatching {
            val json = store.readJsonStale(PREFIX + key) ?: return@runCatching null
            json to now() - (store.ageMsOfJson(PREFIX + key) ?: return@runCatching null)
        }.getOrNull()
    }

    /** 存不下（浏览器空间满了）不影响这一页。 */
    @PublishedApi internal suspend fun put(key: String, json: String?) {
        if (json != null) withContext(dispatcher) { runCatching { store.writeJson(PREFIX + key, json) } }
    }

    private companion object {
        const val PREFIX = "page_"
    }
}

/** 给 [source] 这一页用的存取，记在当前账号下；演示数据、没接缓存的端是 null。 */
fun savedPages(source: Any): SavedPages? =
    if (source is DemoData) null else SavedPagesHost.open?.let { SavedPages(it(AccountContext.activeAccountId)) }

/** 「今天 10:23」「昨天 21:05」「12 月 20 日」。 */
fun savedAtText(at: Long, today: LocalDate = todayOnCampus()): String {
    val date = campusDateTimeOf(at).date
    return when (date) {
        today -> "今天 ${campusClockText(at)}"
        today.minus(1, DateTimeUnit.DAY) -> "昨天 ${campusClockText(at)}"
        else -> "${date.monthNumber} 月 ${date.dayOfMonth} 日"
    }
}

/**
 * 页面副标题：没能更新、还显示着上次的数据时，说明是什么时候的；其他时候是 [normal]。
 * 正在更新时不说：多半一闪就没了，来不及看清。
 *
 * @param at 正显示的这份是什么时候的；null = 已经是刚取到的。
 */
fun savedSubtitle(at: Long?, updating: Boolean, normal: String? = null): String? {
    if (at == null || updating) return normal
    val note = savedAtText(at) + "的数据，没能更新"
    return if (normal.isNullOrBlank()) note else "$normal · $note"
}
