package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/** Fill the report and home caches using the same teaching source and platform-neutral cache rules. */
suspend fun ensureScheduleCache(
    cache: ScheduleCacheStore,
    api: JwxtScheduleSource,
    term: String?,
    studentId: String?,
    isCurrent: () -> Boolean,
    fetchCourses: suspend (String) -> List<CourseItem>,
    holidays: () -> Map<LocalDate, String>,
) {
    val context = currentCoroutineContext()
    fun current(): Boolean {
        context.ensureActive()
        return isCurrent()
    }
    if (!current()) return
    val code = term ?: ScheduleCache.readCurrentTerm(cache) ?: api.currentTerm()
    if (!current()) return
    if (term == null && ScheduleCache.readCurrentTerm(cache) == null) ScheduleCache.writeCurrentTerm(cache, code)
    if (!current()) return
    if (ScheduleCache.readTermList(cache).isEmpty()) ScheduleCache.writeTermList(cache, listOf(code))
    optionalSchedulePart<Unit> {
        if (ScheduleTermStore.read(cache).isEmpty()) api.termList()
        if (!current()) return
        val names = api.termNames()
        if (current()) ScheduleTermStore.merge(cache, names)
    }
    if (!current()) return
    if (ScheduleCache.readStartDate(cache, code) == null) {
        val fetched = api.termStartDate(code)
        if (!current()) return
        val weeks = api.termWeeksOf(code)
        ScheduleCache.courseWriteMutex.withLock {
            if (!current()) return
            if (ScheduleCache.readStartDate(cache, code) == null) {
                ScheduleCache.writeStartDate(cache, code, fetched, weeks)
            }
        }
    }
    if (ScheduleCache.readCourses(cache, code) == null) {
        val fresh = fetchCourses(code)
        ScheduleCache.courseWriteMutex.withLock {
            if (!current()) return
            if (ScheduleCache.readCourses(cache, code) == null) {
                // 和日程页同一处落盘（剔除节假日），否则它下次落地会误报「日程有更新」
                ScheduleCache.storeFreshCourses(cache, code, fresh, holidays())
            }
        }
    }
    // 考试、教材是附带的：拉不到不影响课表
    if (!current()) return
    if (ScheduleCache.readExams(cache, code) == null) {
        val exams = optionalSchedulePart { api.examSchedule(code) }
        if (!current()) return
        if (exams != null) ScheduleCache.writeExams(cache, code, exams, onlyIfMissing = true)
    }
    if (!studentId.isNullOrBlank() && ScheduleCache.readTextbooks(cache, code, Long.MAX_VALUE) == null) {
        val books = optionalSchedulePart { api.textbooks(studentId, code) }
        if (current() && books != null) ScheduleCache.writeTextbooks(cache, code, books, onlyIfMissing = true)
    }
}

private inline fun <T> optionalSchedulePart(read: () -> T): T? = try {
    read()
} catch (error: Exception) {
    if (error is CancellationException || error is AccountSwitchedFailure) throw error
    null
}
