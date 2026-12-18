package com.xjtu.toolbox.schedule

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
    val code = term ?: ScheduleCache.readCurrentTerm(cache) ?: api.currentTerm()
    if (!isCurrent()) return
    if (term == null && ScheduleCache.readCurrentTerm(cache) == null) ScheduleCache.writeCurrentTerm(cache, code)
    if (!isCurrent()) return
    if (ScheduleCache.readTermList(cache).isEmpty()) ScheduleCache.writeTermList(cache, listOf(code))
    runCatching {
        if (ScheduleTermStore.read(cache).isEmpty()) api.termList()
        // 先取回来、确认还是同一个账号再合并
        val names = api.termNames()
        if (isCurrent()) ScheduleTermStore.merge(cache, names)
    }
    if (ScheduleCache.readStartDate(cache, code) == null) {
        val fetched = api.termStartDate(code)
        val weeks = api.termWeeksOf(code)
        ScheduleCache.courseWriteMutex.withLock {
            if (!isCurrent()) return
            if (ScheduleCache.readStartDate(cache, code) == null) {
                ScheduleCache.writeStartDate(cache, code, fetched, weeks)
            }
        }
    }
    if (ScheduleCache.readCourses(cache, code) == null) {
        val fresh = fetchCourses(code)
        ScheduleCache.courseWriteMutex.withLock {
            if (!isCurrent()) return
            if (ScheduleCache.readCourses(cache, code) == null) {
                // 和日程页同一处落盘（剔除节假日），否则它下次落地会误报「日程有更新」
                ScheduleCache.storeFreshCourses(cache, code, fresh, holidays())
            }
        }
    }
    // 考试、教材是附带的：拉不到不影响课表
    if (ScheduleCache.readExams(cache, code) == null) {
        val exams = runCatching { api.examSchedule(code) }.getOrNull()
        if (exams != null && isCurrent()) ScheduleCache.writeExams(cache, code, exams)
    }
    if (!studentId.isNullOrBlank() && ScheduleCache.readTextbooks(cache, code, Long.MAX_VALUE) == null) {
        val books = runCatching { api.textbooks(studentId, code) }.getOrNull()
        if (books != null && isCurrent()) ScheduleCache.writeTextbooks(cache, code, books)
    }
}
