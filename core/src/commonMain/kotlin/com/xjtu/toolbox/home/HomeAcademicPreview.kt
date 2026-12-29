package com.xjtu.toolbox.home

import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.judge.JudgeStatus
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.jwapp.JwappScoreCache
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.plus

data class CachedHomeStat(val stat: HomeStat, val validThrough: Long) {
    companion object {
        fun throughCampusDay(stat: HomeStat, now: Long): CachedHomeStat {
            val tomorrow = LocalDateTime(campusDateTimeOf(now).date.plus(1, DateTimeUnit.DAY), LocalTime(0, 0))
            return CachedHomeStat(stat, campusEpochMsOf(tomorrow) - 1)
        }
    }
}

/** 预读只检查有效期，不因首页时限较短而删除功能页的缓存。 */
internal class HomePreviewCache(
    private val cache: ScheduleCacheStore, private val clock: () -> Long,
) : ScheduleCacheStore by cache {
    var validThrough = Long.MAX_VALUE
        private set

    override fun readJson(key: String, ttlMs: Long): String? {
        val now = clock()
        val age = cache.ageMsOfJson(key) ?: return null
        val limit = minOf(ttlMs, MobileHomeSummaries.PUSHED_TTL_MS)
        if (age !in 0L..limit) return null
        val raw = cache.readJsonStale(key) ?: return null
        validThrough = minOf(validThrough, now + (limit - age))
        return raw
    }
}

/** 成绩明细只使用成绩页已有缓存，不推进新成绩游标、不生成通知。 */
internal suspend fun cachedScoreHome(cache: ScheduleCacheStore, clock: () -> Long): CachedHomeStat? {
    val local = HomePreviewCache(cache, clock)
    val terms = StoreJwappScoreCache(local).read(JwappScoreCache.DEFAULT_TTL_MS) ?: return null
    val stat = scoreHomeStat(terms, ScheduleCache.readCurrentTerm(cache)) ?: return null
    return CachedHomeStat(stat, local.validThrough)
}

/** 没有完整统计时只提示查看收纳，不从消息中推算门数、分数或出勤率。 */
internal fun cachedAcademicNotice(id: String, inbox: InboxData, now: Long): CachedHomeStat? {
    val (category, label) = when (id) {
        AppRoute.JwappScore.id -> InboxCategories.GRADE to CoreStrings.current.homeAcademicPreviewNewGradeAlert
        AppRoute.Attendance.id -> InboxCategories.ATTENDANCE to CoreStrings.current.homeAcademicPreviewAttendanceAlert
        else -> return null
    }
    // 收纳按到达顺序追加，同一毫秒的同标题提醒由后到的那条代表这一组。
    val messages = inbox.messages.asReversed().filter {
        it.category == category && it.route == id &&
            !it.sticky && it.time > 0 && it.time <= now
    }
    val item = InboxRules.groups(inbox.copy(messages = messages), now)
        .firstOrNull { it.unread && it.latest.id !in inbox.bubbled }?.latest ?: return null
    val date = campusDateTimeOf(item.time).date
    // 考勤提醒来自本周查询，跨周时和完整考勤卡片一起失效。
    val bound = if (id == AppRoute.Attendance.id) {
        minOf(item.time + HomeFeedSpec.ATTENDANCE.ttlMs - 1, attendanceWeekEnd(date))
    } else Long.MAX_VALUE
    val expiry = minOf(
        bound,
        item.time + MobileHomeSummaries.PUSHED_TTL_MS,
        item.time + InboxRules.KEEP_MS - 1,
        if (item.expiresAt > 0) item.expiresAt - 1 else Long.MAX_VALUE,
    )
    if (now > expiry) return null
    return CachedHomeStat(HomeStat(label, CoreStrings.current.homeAcademicPreviewUnreadInbox(date.monthNumber, date.dayOfMonth)), expiry)
}

private fun attendanceWeekEnd(date: LocalDate): Long {
    val nextMonday = date.plus(8 - date.dayOfWeek.isoDayNumber, DateTimeUnit.DAY)
    return campusEpochMsOf(LocalDateTime(nextMonday, LocalTime(0, 0))) - 1
}

/**
 * 只读当前学期已合并的流水。AttendanceRecordStore.mergedShard 保留全量记录并覆盖更正，
 * 增量刷新不延长整周统计的有效期。仅有增量或全量已过期时不能推算出勤率。
 */
suspend fun cachedAttendanceHome(
    term: String, now: Long, fullScanAt: Long, fetchedAt: Long, ttl: Long,
    records: List<AttendanceWaterRecord>,
    aggregate: suspend (List<AttendanceWaterRecord>) -> List<CourseAttendanceStat>,
): CachedHomeStat? {
    if (term.isBlank() || fullScanAt <= 0L || fetchedAt !in fullScanAt..now || now - fullScanAt !in 0L..ttl) return null
    val today = campusDateTimeOf(now).date
    val monday = today.minus(today.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)
    if (campusDateTimeOf(fullScanAt).date < monday) return null
    val from = monday.toString()
    val through = campusDateTimeOf(fetchedAt).date.toString()
    val weekly = records.filter { it.date in from..through && it.termString == term }
    if (weekly.isEmpty() || weekly.any { it.status == WaterType.UNKNOWN || it.courseName.isBlank() }) return null
    val stats = aggregate(weekly)
    if (stats.sumOf { it.total } != weekly.size) return null
    return CachedHomeStat(attendanceHomeStat(stats), minOf(fullScanAt + ttl, attendanceWeekEnd(today)))
}

/** 仅取当前分类仍可见的学校待办。沿用收纳的忽略、关闭和到期规则，不读标题或正文。 */
internal fun cachedHomeTodos(inbox: InboxData, category: String, spec: HomeFeedSpec, now: Long): List<InboxItem> {
    val pending = inbox.todos[category] ?: return emptyList()
    val selected = inbox.copy(todos = mapOf(category to pending))
    return InboxRules.todos(selected, now).filter {
        it.category == category && it.route == spec.route.id && !it.sticky &&
            it.time > 0L && now - it.time in 0L until spec.ttlMs
    }
}

/** 评教待办只证明上次查询还有课程未评。不能从文案推断总数，也不能把没有待办当成已完成。 */
internal fun cachedJudgeHome(inbox: InboxData, now: Long): CachedHomeStat? {
    val todo = cachedHomeTodos(inbox, InboxCategories.JUDGE, HomeFeedSpec.JUDGE, now)
        .singleOrNull { it.id == "judge" } ?: return null
    val date = campusDateTimeOf(todo.time).date
    val until = todo.time + JudgeStatus.TTL_MS - 1
    return CachedHomeStat(
        HomeStat(CoreStrings.current.homeAcademicPreviewCourseEvaluationsPending, CoreStrings.current.homeAcademicPreviewLastChecked(date.monthNumber, date.dayOfMonth)),
        if (todo.expiresAt > 0L) minOf(until, todo.expiresAt - 1) else until,
    )
}
