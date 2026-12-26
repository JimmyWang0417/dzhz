package com.xjtu.toolbox.schedule

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.DynamicScheduleNotice
import com.xjtu.toolbox.notification.noticeAt
import com.xjtu.toolbox.notification.planDynamicSchedule
import com.xjtu.toolbox.notification.todayScheduleItems
import com.xjtu.toolbox.notification.walkHintText
import com.xjtu.toolbox.notification.walkPlanFor
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.weather.CampusWeather
import com.xjtu.toolbox.weather.CampusWeatherStore
import com.xjtu.toolbox.weather.cachedReservationRainHint
import com.xjtu.toolbox.weather.classRainHint
import kotlinx.datetime.toLocalDateTime
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

class DynamicScheduleNoticeSource(
    internal val cache: ScheduleCacheStore,
    internal val revisions: Flow<Long>,
    internal val custom: CustomCourseStore,
    internal val accountId: String,
    private val holidays: () -> Set<LocalDate>,
    internal val isCurrent: () -> Boolean,
) {
    internal fun cached(): CachedScheduleNotice? {
        val term = ScheduleCache.readCurrentTerm(cache) ?: return null
        return CachedScheduleNotice(
            term,
            ScheduleCache.readStartDate(cache, term),
            ScheduleCache.readOptimizedCourses(cache, term, Long.MAX_VALUE)
                ?: ScheduleCache.readRawCourses(cache, term, Long.MAX_VALUE).orEmpty(),
            holidays(),
        )
    }
}

internal data class CachedScheduleNotice(
    val term: String,
    val start: LocalDate?,
    val courses: List<CourseItem>,
    val holidays: Set<LocalDate>,
)

/** Update while the application is visible. The OS removes the notice at its expiry even if the app leaves. */
@Composable
fun BindForegroundScheduleNotice(
    enabled: Boolean,
    walkHint: Boolean,
    source: DynamicScheduleNoticeSource?,
    refreshAccess: suspend () -> Boolean,
    show: suspend (DynamicScheduleNotice?, clickUri: String, current: (() -> Boolean)?) -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val clickUri = checkNotNull(XjtuDeepLink.linkFor(AppRoute.Schedule))
    LaunchedEffect(lifecycle, source, enabled, walkHint) {
        if (!enabled || source == null) show(null, clickUri, source?.isCurrent)
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val canPost = refreshAccess()
            if (!canPost || !enabled || source == null) {
                show(null, clickUri, source?.isCurrent)
                return@repeatOnLifecycle
            }
            source.revisions.map { source.cached() }.distinctUntilChanged().collectLatest { cached ->
                if (cached == null || !source.isCurrent()) {
                    show(null, clickUri, source.isCurrent)
                    return@collectLatest
                }
                source.custom.observeByTerm(source.accountId, cached.term)
                    .combine(CampusWeatherStore.snapshots) { custom, _ -> custom }
                    .collectLatest { custom ->
                    val courses = cached.courses + custom.map { it.toCourseItem() }
                    while (currentCoroutineContext().isActive && source.isCurrent()) {
                        val now = Clock.System.now()
                        val nowMs = now.toEpochMilliseconds()
                        val items = todayScheduleItems(courses, cached.start, now, cached.holidays)
                        val plan = planDynamicSchedule(items, now)
                        val walk = if (walkHint && !plan.ongoing) plan.current?.let { walkPlanFor(items, it) } else null
                        // 订阅首页更新，提醒本身只读缓存，不触发网络请求。
                        val item = plan.current?.takeUnless { plan.ongoing }
                        val weather = item?.let { CampusWeatherStore.cached(now) }
                        val venueRain = weather?.cachedReservationRainHint(source.cache, source.accountId, now)
                        val classRain = item?.let {
                            val course = it.course
                            weather?.classRainHint(
                                now.toLocalDateTime(CampusTimeZone).date, course.courseName, course.location,
                                course.startSection, course.endSection, it.startMinute, it.endMinute, now,
                            )
                        }
                        val rain = listOfNotNull(classRain, venueRain?.text).joinToString(" · ").ifEmpty { null }
                        val expiry = minOf(
                            weather?.takeIf { rain != null }?.let { (it.fetchedAt + CampusWeather.MAX_AGE_SECONDS) * 1000 }
                                ?: Long.MAX_VALUE,
                            venueRain?.validUntil?.toEpochMilliseconds() ?: Long.MAX_VALUE,
                        )
                        if (!source.isCurrent()) return@collectLatest
                        show(plan.noticeAt(nowMs, walk?.let { walkHintText(it, nowMs) }, rain, expiry), clickUri, source.isCurrent)
                        val next = minOf(plan.nextRefreshAt, walk?.leaveAt?.takeIf { it > nowMs } ?: Long.MAX_VALUE, expiry)
                        delay((next - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1))
                    }
                }
            }
        }
    }
}
