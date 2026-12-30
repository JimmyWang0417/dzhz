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

/** 单账号会话内的课程关联缓存；思源学堂与考勤互不阻塞。 */
internal class CourseLinkCache(
    private val accountId: String?,
    private val current: () -> Boolean,
    private val publishIfCurrent: (() -> Unit) -> Unit = { publish -> if (current()) publish() },
) {
    private val lmsLock = Mutex()
    private val attendanceLock = Mutex()
    private var courses: List<LmsCourseSummary>? = null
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

    private suspend fun lmsCourses(fetch: suspend () -> List<LmsCourseSummary>?) = lmsLock.withLock {
        optional {
            courses ?: fetch()?.also { rows ->
                currentCoroutineContext().ensureActive()
                publishIfCurrent { courses = rows }
            }
        }
    }

    suspend fun lms(course: CourseItem, fetch: suspend () -> List<LmsCourseSummary>?) =
        lmsCourses(fetch)?.let { lmsCourseMatched(it, course) }

    suspend fun replay(
        session: LessonSession,
        fetch: suspend () -> List<LmsCourseSummary>?,
        activities: suspend (Int) -> List<LmsActivity>,
        metadata: suspend (LmsActivity) -> LmsActivity,
        hasReplay: suspend (LmsActivity) -> Boolean,
    ): LessonReplayLink? = optional {
        val all = lmsCourses(fetch) ?: return@optional null
        resolveLessonReplay(session, all, activities, metadata, hasReplay)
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
