package com.xjtu.toolbox.schedule

/** 从本地缓存读「下一场考试」，不发任何请求。 */
fun cachedNextExam(cache: ScheduleCacheStore): ExamCountdown.Next? = ExamCountdown.next(cachedExams(cache))

/** 本学期存在本地的考试；没有缓存或读坏了是空表。 */
fun cachedExams(cache: ScheduleCacheStore): List<ExamItem> = try {
    ScheduleCache.readCurrentTerm(cache)?.let { term -> ScheduleCache.readExams(cache, term) }.orEmpty()
} catch (_: Exception) {
    emptyList()
}
