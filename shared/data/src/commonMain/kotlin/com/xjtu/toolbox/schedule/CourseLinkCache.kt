package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceRecordStore as Store
import com.xjtu.toolbox.attendance.AttendanceSource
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

/** One account session. Keep LMS and attendance independent so neither blocks the other. */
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

    suspend fun lms(course: CourseItem, fetch: suspend () -> List<LmsCourseSummary>?) = lmsLock.withLock {
        optional {
            val all = courses ?: fetch()?.also { rows ->
                currentCoroutineContext().ensureActive()
                publishIfCurrent { courses = rows }
            } ?: return@optional null
            lmsCourseMatched(all, course)
        }
    }

    suspend fun attendance(
        postgraduate: Boolean,
        term: String,
        sealedTerm: Boolean,
        storage: Boolean,
        source: suspend () -> AttendanceSource?,
    ): SlotAttendanceMarks? = attendanceLock.withLock {
        optional {
            val key = postgraduate to term
            marks?.takeIf { it.first == key }?.let { return@optional it.second }
            val shard = if (storage) Store.load(postgraduate, term, accountId) else null
            val plan = Store.planFor(shard, sealedTerm, force = false)
            if (plan == Store.Plan.NONE && shard != null) return@optional attendanceMarksOf(shard.records)
            val api = source() ?: return@optional null
            val matched = optional { api.getTermList() }?.firstOrNull { it.code.isNotBlank() && it.code == term }
            if (!current()) return@optional null
            val incremental = plan == Store.Plan.INCREMENTAL
            val today = todayOnCampus()
            val all = when {
                matched == null -> api.getWaterRecords()
                incremental -> api.getWaterRecords(
                    matched.bh, today.minus(Store.INCREMENTAL_DAYS, DateTimeUnit.DAY).toString(), today.toString(),
                )
                else -> api.getWaterRecords(matched.bh, matched.startDate, matched.endDate)
            }
            // Without a matching semester ID, only explicitly labelled rows are trustworthy (#1025).
            val fresh = all.filter {
                term.isBlank() || it.termString == term || (matched != null && it.termString.isBlank())
            }
            val records = if (incremental && shard != null) Store.merge(fresh, shard.records) else fresh
            val index = attendanceMarksOf(records)
            currentCoroutineContext().ensureActive()
            publishIfCurrent {
                if (storage && matched != null) {
                    val now = Clock.System.now().toEpochMilliseconds()
                    Store.save(postgraduate, Store.Shard(
                        termCode = term, records = records, fetchedAt = now,
                        fullScanAt = if (incremental) shard?.fullScanAt ?: now else now,
                        sealed = !incremental && sealedTerm,
                    ), accountId)
                }
                marks = key to index
            }
            index
        }
    }
}
