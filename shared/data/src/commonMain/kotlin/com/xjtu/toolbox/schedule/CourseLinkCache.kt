package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceRecordStore as Store
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.TermInfo
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/** 单账号会话内的课程关联缓存；思源学堂与考勤互不阻塞。 */
internal class CourseLinkCache(
    private val accountId: String?,
    private val current: () -> Boolean,
    private val clock: TimeSource = TimeSource.Monotonic,
    private val publishIfCurrent: (() -> Unit) -> Unit = { publish -> if (current()) publish() },
) {
    private val lmsLock = Mutex()
    private val attendanceLock = Mutex()
    private var courses: List<LmsCourseSummary>? = null
    private var nextReplayRefresh: TimeMark? = null
    private var marks: Pair<Pair<Boolean, String>, SlotAttendanceMarks>? = null

    private suspend fun <T> optional(read: suspend () -> T?): T? = try {
        currentCoroutineContext().ensureActive()
        if (current()) read()?.takeIf { current() } else null
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    // 持有 lmsLock 时调用。空响应不覆盖已有课程，也不让一次空结果影响整个登录会话。
    private suspend fun loadCourses(fetch: suspend () -> List<LmsCourseSummary>?) = optional {
        val rows = fetch()?.takeIf { it.isNotEmpty() }
        currentCoroutineContext().ensureActive()
        if (rows != null) publishIfCurrent { courses = rows }
        rows
    }

    suspend fun lms(course: CourseItem, fetch: suspend () -> List<LmsCourseSummary>?) = optional {
        lmsLock.withLock { courses ?: loadCourses(fetch) }?.let { lmsCourseMatched(it, course) }
    }

    suspend fun replay(
        session: LessonSession,
        fetch: suspend () -> List<LmsCourseSummary>?,
        activities: suspend (Int) -> List<LmsActivity>,
        metadata: suspend (LmsActivity) -> LmsActivity,
        hasReplay: suspend (LmsActivity) -> Boolean,
    ): LessonReplayLink? = optional {
        suspend fun resolve(rows: List<LmsCourseSummary>) = resolveLessonReplay(
            session, rows,
            activities = { check(current()); activities(it) },
            metadata = { check(current()); metadata(it) },
            hasReplay = { check(current()); hasReplay(it) },
        )

        // 查活动和回放时不占课程列表锁。只要找到了课程（即使没有录像）就不再拉列表。
        val cached = lmsLock.withLock { courses }
        if (cached != null) resolve(cached)?.let { return@optional it }
        val latest = lmsLock.withLock {
            if (!current()) return@withLock null
            if (courses !== cached) return@withLock courses
            if (nextReplayRefresh?.hasNotPassedNow() == true) return@withLock null
            val rows = loadCourses(fetch)
            // 同一份全量列表的缺课重试按账号限频。首次空响应允许下次重新加载。
            if (courses != null) publishIfCurrent { nextReplayRefresh = clock.markNow() + 1.minutes }
            rows
        } ?: return@optional null
        // 同一份目录不必再检查一遍所有候选班级的课次。
        if (latest == cached) null else resolve(latest)
    }

    suspend fun attendance(
        postgraduate: Boolean,
        term: String,
        sealedTerm: Boolean,
        storageEnabled: () -> Boolean,
        source: suspend () -> AttendanceSource?,
    ): SlotAttendanceMarks? = attendanceLock.withLock {
        optional {
            val key = postgraduate to term
            marks?.takeIf { it.first == key }?.let { return@optional it.second }
            val shard = if (storageEnabled()) Store.load(postgraduate, term, accountId) else null
            val plan = Store.planFor(shard, sealedTerm, force = false)
            if (plan == Store.Plan.NONE && shard != null) return@optional attendanceMarksOf(shard.records)
            val api = source() ?: return@optional null
            val matched = findTerm(api, term)
            if (!current()) return@optional null
            val incremental = plan == Store.Plan.INCREMENTAL
            val all = fetchWaterRecords(api, matched, incremental)
            val records = filterAndMergeRecords(all, term, matched, incremental, shard)
            val index = attendanceMarksOf(records)
            currentCoroutineContext().ensureActive()
            publishIfCurrent {
                // 回写时刻再次核对当前落盘开关，避免刷新途中关闭持久化后仍写入分片。
                if (storageEnabled() && matched != null) {
                    saveAttendanceShard(postgraduate, term, records, incremental, sealedTerm, shard)
                }
                marks = key to index
            }
            index
        }
    }

    private suspend fun findTerm(api: AttendanceSource, term: String): TermInfo? =
        optional { api.getTermList() }?.firstOrNull { it.code.isNotBlank() && it.code == term }

    private suspend fun fetchWaterRecords(
        api: AttendanceSource,
        matched: TermInfo?,
        incremental: Boolean,
    ): List<AttendanceWaterRecord> = when {
        matched == null -> api.getWaterRecords()
        incremental -> {
            val today = todayOnCampus()
            val from = today.minus(Store.INCREMENTAL_DAYS, DateTimeUnit.DAY).toString()
            api.getWaterRecords(matched.bh, from, today.toString())
        }
        else -> api.getWaterRecords(matched.bh, matched.startDate, matched.endDate)
    }

    private fun filterAndMergeRecords(
        all: List<AttendanceWaterRecord>,
        term: String,
        matched: TermInfo?,
        incremental: Boolean,
        shard: Store.Shard?,
    ): List<AttendanceWaterRecord> {
        // 没有匹配到学期编号时，仅信任显式带有学期标记的记录（#1025）。
        val fresh = all.filter {
            term.isBlank() || it.termString == term || matched != null && it.termString.isBlank()
        }
        return if (incremental && shard != null) Store.merge(fresh, shard.records) else fresh
    }

    private fun saveAttendanceShard(
        postgraduate: Boolean,
        term: String,
        records: List<AttendanceWaterRecord>,
        incremental: Boolean,
        sealedTerm: Boolean,
        shard: Store.Shard?,
    ) {
        val now = Clock.System.now().toEpochMilliseconds()
        Store.save(postgraduate, Store.Shard(
            termCode = term,
            records = records,
            fetchedAt = now,
            fullScanAt = if (incremental) shard?.fullScanAt ?: now else now,
            sealed = !incremental && sealedTerm,
        ), accountId)
    }
}
