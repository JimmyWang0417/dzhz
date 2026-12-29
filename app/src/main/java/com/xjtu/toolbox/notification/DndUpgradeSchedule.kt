package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusZoneId
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import java.time.ZonedDateTime
import kotlin.time.Instant

/**
 * 换包会清空课表缓存（[DataCache.clearIfPackageChanged]），到下次打开应用、拿到新课表之前，
 * 靠这一份接上当天和次日的勿扰。只有时间，没有课名、地点和教师，不能拿去给首页或通知用。
 */
@Serializable
internal data class DndUpgradeSchedule(
    val term: String,
    val start: LocalDate,
    val times: List<Pair<Long, Long>>,
    val expires: Long,
) {
    val windows: List<DndWindow> get() = times.map { (start, end) -> DndWindow(start, end) }

    companion object {
        internal const val KEY = "dnd_upgrade_v1"

        fun capture(
            cache: ScheduleCacheStore,
            now: ZonedDateTime = ZonedDateTime.now(CampusZoneId),
        ): Pair<String, String>? {
            val term = ScheduleCache.readCurrentTerm(cache) ?: return null
            val start = ScheduleCache.readStartDate(cache, term) ?: return null
            val courses = ScheduleCache.readOptimizedCourses(cache, term, Long.MAX_VALUE)
                ?: ScheduleCache.readRawCourses(cache, term, Long.MAX_VALUE).orEmpty()
            val holidays = HolidayApi.peekCached(cache).keys
            val times = listOf(now, now.plusDays(1)).flatMap { day ->
                val instant = Instant.fromEpochMilliseconds(day.toInstant().toEpochMilli())
                todayScheduleItems(courses, start, instant, holidays).map { it.startAt to it.endAt }
            }
            val expires = now.toLocalDate().plusDays(2).atStartOfDay(CampusZoneId).toInstant().toEpochMilli()
            return KEY to AppJson.encodeToString(DndUpgradeSchedule(term, start, times, expires))
        }

        /** 过期、换了学期或已经有了新课表就丢掉。[loaded]：新课表已在缓存里。 */
        fun read(
            cache: DataCache,
            term: String?,
            start: LocalDate?,
            loaded: Boolean,
            enabled: Boolean,
            nowMs: Long = System.currentTimeMillis(),
        ): DndUpgradeSchedule? {
            val saved = cache.read<DndUpgradeSchedule>(KEY) ?: return null
            val replaced = term != null && term != saved.term || start != null && (loaded || start != saved.start)
            if (enabled && nowMs < saved.expires && !replaced) return saved
            cache.invalidate(KEY)
            return null
        }
    }
}
