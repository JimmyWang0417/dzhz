package com.xjtu.toolbox.weather

import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.venue.OrderDetail
import com.xjtu.toolbox.venue.OrderInfo
import com.xjtu.toolbox.venue.VenueOrderCache
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

fun CampusWeather.classRainHint(
    date: LocalDate,
    courseName: String,
    place: String,
    section: Int,
    endSection: Int,
    startMinute: Int,
    endMinute: Int,
    now: Instant,
): String? = if (
    section > 0 && listOf("体育", "体能", "田径", "足球", "篮球", "网球", "定向越野").any { it in courseName } &&
    isOutdoorSportsPlace(place) && rainDuring(date, startMinute, endMinute, now)
) {
    if (endSection > section) "第 $section–$endSection 节课期间有雨" else "第 $section 节有雨"
} else null

data class ReservationRainHint(val text: String, val start: Instant, val validUntil: Instant)

fun CampusWeather.reservationRainHint(order: OrderInfo, now: Instant): ReservationRainHint? {
    if (order.status != 1) return null
    val today = now.toLocalDateTime(CampusTimeZone).date
    return order.details.mapNotNull { detail ->
        if (detail.date != today.toString() || !isOutdoorSportsPlace("${detail.serviceName} ${detail.areaName}")) return@mapNotNull null
        val (start, end) = detail.minutes() ?: return@mapNotNull null
        if (!rainDuring(today, start, end, now)) return@mapNotNull null
        val startAt = LocalDateTime(today, LocalTime(start / 60, start % 60)).toInstant(CampusTimeZone)
        startAt.takeIf { it > now }?.let {
            val expiresAt = Instant.fromEpochSeconds(fetchedAt + CampusWeather.MAX_AGE_SECONDS)
            ReservationRainHint("${detail.timeSlot} 场地预约时段有雨", it, minOf(it, expiresAt))
        }
    }.minByOrNull { it.start }
}

suspend fun CampusWeather.cachedReservationRainHint(cache: ScheduleCacheStore, owner: String, now: Instant): ReservationRainHint? {
    val saved = VenueOrderCache.readForReminder(SavedPages(cache), owner) ?: return null
    if (now.toEpochMilliseconds() - saved.at !in 0 until 86_400_000L) return null
    val expiry = Instant.fromEpochMilliseconds(saved.at + 86_400_000L)
    return saved.value.mapNotNull { reservationRainHint(it, now) }.minByOrNull { it.start }
        ?.let { it.copy(validUntil = minOf(it.validUntil, expiry)) }
}

/** `19:00-20:00` 的起止分钟；认不出来返回 null。 */
internal fun OrderDetail.minutes(): Pair<Int, Int>? {
    val parts = timeSlot.split('-', '–', '—', '~', '～')
    if (parts.size != 2) return null
    fun parse(value: String): Int? {
        val text = value.trim()
        val hour = text.substringBefore(':').toIntOrNull() ?: return null
        val minute = text.substringAfter(':', "").toIntOrNull() ?: return null
        if (hour !in 0..24 || minute !in 0..59 || hour == 24 && minute != 0) return null
        return hour * 60 + minute
    }
    return (parse(parts[0]) ?: return null) to (parse(parts[1]) ?: return null)
}
