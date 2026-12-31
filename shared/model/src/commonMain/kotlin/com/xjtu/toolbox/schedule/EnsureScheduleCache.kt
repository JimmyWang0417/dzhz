package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate

/**
 * [term]（默认本学期）的课表、开学日期、考试表、教材缺哪样补哪样。装新包会清掉缓存，
 * 首页、小岱、手账不能等用户进日程页才有。教材要学号，[studentId] 为空就不补。
 *
 * [isCurrent] 在每次落盘前问一遍：期间切了账号，可能已经用新账号会话取到的结果就不写进旧账号的缓存。
 */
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
    if (ScheduleCache.readCurrentTerm(cache) == null) {
        // 点名补历史学期时也得知道本学期是哪个，不然小岱答不了，首页会把历史学期当成本学期
        val now = if (term == null) code else optionalSchedulePart { api.currentTerm() }
        if (!current()) return
        if (now != null) ScheduleCache.writeCurrentTerm(cache, now)
    }
    if (!current()) return
    // 点名补某个学期时不写学期列表：列表第一个会被当成本学期
    if (term == null && ScheduleCache.readTermList(cache).isEmpty()) ScheduleCache.writeTermList(cache, listOf(code))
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
        val fresh = try {
            fetchCourses(code)
        } catch (e: ScheduleChangesMissing) {
            // 走到这里说明本机一份都没有：没调过课的原样也比空着强
            e.courses
        }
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
