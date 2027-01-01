package com.xjtu.toolbox.liveview

import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibraryCountdownKind
import com.xjtu.toolbox.library.LibraryCountdownRules
import com.xjtu.toolbox.notification.TimedReminder
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ExamSchedule
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn

/**
 * Pure cross-platform policy for campus live activity surfaces (e.g. LiveView / Live Activities).
 *
 * Privacy invariant: snapshots carry only display titles, campus location, timing, and
 * run distance/duration — never student IDs, tokens, or account identifiers.
 * When `showExamPlace == false`, exam payloads redact both location and seat number.
 */
object CampusLiveActivityPolicy {
    const val NEXT_CLASS_LEAD_MINUTES = 30
    const val EXAM_LEAD_MINUTES = 60
    const val VENUE_LEAD_MINUTES = 30
    const val BUS_LEAD_MINUTES = 30
    const val CROSS_ROOM_PREVIEW_MINUTES = 10
    const val CROSS_ROOM_BREAK_MAX_MINUTES = 30

    const val CLASS_LIVE_VIEW_ID = 4101
    const val RUN_LIVE_VIEW_ID = 4102
    const val LIBRARY_LIVE_VIEW_ID = 4103
    const val BUS_LIVE_VIEW_ID = 4104
    const val EXAM_LIVE_VIEW_ID = 4105
    const val VENUE_LIVE_VIEW_ID = 4106

    val ALL_LIVE_VIEW_IDS: List<Int> = listOf(
        CLASS_LIVE_VIEW_ID,
        RUN_LIVE_VIEW_ID,
        LIBRARY_LIVE_VIEW_ID,
        BUS_LIVE_VIEW_ID,
        EXAM_LIVE_VIEW_ID,
        VENUE_LIVE_VIEW_ID,
    )

    const val EVENT_SCHEDULE = "QUEUE"
    const val EVENT_SPORTS = "WORKOUT"

    const val LAYOUT_DEFAULT = "default"
    const val LAYOUT_PROGRESS = "progress"
    const val LAYOUT_PICKUP = "pickup"
    const val LAYOUT_FLIGHT = "flight"

    const val COLOR_CRIMSON = "#FFAF342A"
    const val COLOR_GREEN = "#FF16A34A"
    const val COLOR_BLUE = "#FF2563EB"
    const val COLOR_AMBER = "#FFD97706"
    const val COLOR_TEAL = "#FF0D9488"
    const val COLOR_PAUSED = "#FF6B7280"

    enum class LibraryMode {
        CHECK_IN,
        AWAY,
    }

    sealed interface Snapshot {
        data object None : Snapshot

        data class NextClass(
            val courseName: String,
            val location: String,
            val startMinuteOfDay: Int,
            val endMinuteOfDay: Int,
            val remainingMinutes: Int,
            val inProgress: Boolean,
            val timeRangeText: String = "",
            /** Populated during a back-to-back cross-classroom break (triggers FlightLayout). */
            val previousLocation: String? = null,
            val previousEndMinuteOfDay: Int? = null,
            /** Populated during the last 10 min of Class 1 when Class 2 is in a different room. */
            val followingCrossRoomCourse: String? = null,
            val followingCrossRoomLocation: String? = null,
            val followingStartMinuteOfDay: Int? = null,
            /** True when immediately following a class in the same classroom (no room change needed). */
            val sameRoomBackToBack: Boolean = false,
            /** Optional local walking estimate from CampusMaps (e.g. "步行约 7 分钟"). */
            val walkHintText: String = "",
        ) : Snapshot

        data class SportsRun(
            val elapsedSeconds: Long,
            val distanceText: String,
            val paused: Boolean,
            val progressPercent: Int? = null,
            val paceText: String = "",
        ) : Snapshot

        data class LibrarySeat(
            val seatLabel: String,
            val areaName: String = "",
            val mode: LibraryMode,
            val remainingSeconds: Long,
            val totalSeconds: Long,
            val deadlineEpochMs: Long? = null,
        ) : Snapshot

        data class ShuttleBus(
            val origin: String,
            val destination: String,
            val departureTimeText: String,
            val remainingMinutes: Int,
            val departureEpochMs: Long? = null,
        ) : Snapshot

        data class UpcomingExam(
            val courseName: String,
            val location: String,
            val seatNumber: String,
            val showExamPlace: Boolean,
            val remainingMinutes: Int,
            val startEpochMs: Long? = null,
        ) : Snapshot

        data class VenueBooking(
            val venueName: String,
            val courtLabel: String,
            val slotText: String,
            val remainingMinutes: Int,
            val startEpochMs: Long? = null,
        ) : Snapshot
    }

    data class ClassCandidate(
        val courseName: String,
        val location: String,
        val startMinuteOfDay: Int,
        val endMinuteOfDay: Int,
        val timeRangeText: String = "",
        val walkHintText: String = "",
    )

    data class BusCandidate(
        val origin: String,
        val destination: String,
        val departureMinuteOfDay: Int,
        val departureTimeText: String,
        val departureEpochMs: Long? = null,
    )

    data class ExamCandidate(
        val courseName: String,
        val location: String,
        val seatNumber: String,
        val startMinuteOfDay: Int,
        val startEpochMs: Long? = null,
    )

    data class VenueCandidate(
        val venueName: String,
        val courtLabel: String,
        val slotText: String,
        val startMinuteOfDay: Int,
        val endMinuteOfDay: Int,
        val startEpochMs: Long? = null,
    )

    data class Payload(
        val id: Int,
        val event: String,
        val sequence: Int,
        val title: String,
        val content: String,
        val capsuleText: String,
        val clickUri: String,
        val countdownEndMs: Long? = null,
        val paused: Boolean = false,
        val layoutStyle: String = LAYOUT_DEFAULT,
        val accentColor: String? = null,
        val progress: Int? = null,
        val pickupTitle: String? = null,
        val pickupContent: String? = null,
        val flightFirstTitle: String? = null,
        val flightFirstContent: String? = null,
        val flightLastTitle: String? = null,
        val flightLastContent: String? = null,
        val flightAdditionalText: String? = null,
        val badgeText: String? = null,
        val aliveSeconds: Int? = null,
    )

    private fun normalizedRoom(room: String): String =
        room.trim().replace(" ", "").replace("\t", "").lowercase()

    private fun formatHm(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 24 * 60 - 1)
        return "${formatTwoDigits(clamped / 60)}:${formatTwoDigits(clamped % 60)}"
    }

    private fun aliveSecondsFor(durationSeconds: Long): Int? {
        if (durationSeconds < 15L) return null
        return durationSeconds.coerceAtMost(28_800L).toInt()
    }

    /**
     * Estimates campus walking time between two buildings using the bundled OSM graph (`CampusMaps`).
     * Returns empty string when either location is unknown or both point to the same classroom.
     */
    fun estimateWalkHint(fromLocation: String, toLocation: String): String {
        val from = fromLocation.trim()
        val to = toLocation.trim()
        if (from.isEmpty() || to.isEmpty() || normalizedRoom(from) == normalizedRoom(to)) return ""
        val origin = CampusMaps.find(from)?.second ?: return ""
        val target = CampusMaps.find(to)?.second ?: return ""
        val mins = CampusMaps.walkMinutes(origin, target)
        return if (mins > 0) "步行约 ${mins} 分钟" else ""
    }

    /** Converts cached schedule exams occurring on [date] into LiveView exam candidates. */
    fun examsFromSchedule(exams: List<ExamItem>, date: LocalDate): List<ExamCandidate> {
        val dayStart = date.atStartOfDayIn(CampusTimeZone)
        return ExamSchedule.onDate(exams, date).mapNotNull { entry ->
            val startMinute = entry.startMinute ?: return@mapNotNull null
            ExamCandidate(
                courseName = entry.exam.courseName.ifBlank { "考试" },
                location = entry.exam.location,
                seatNumber = entry.exam.seatNumber,
                startMinuteOfDay = startMinute,
                startEpochMs = (dayStart + startMinute.minutes).toEpochMilliseconds(),
            )
        }
    }

    /** Converts today's tracked shuttle bus [TimedReminder] entries into [BusCandidate]s. */
    fun busesFromTimedReminders(
        reminders: List<TimedReminder>,
        today: LocalDate,
        nowEpochMs: Long,
    ): List<BusCandidate> = reminders.mapNotNull { item ->
        if (item.route != "campus_bus" || item.until <= nowEpochMs) return@mapNotNull null
        val dt = campusDateTimeOf(item.until)
        if (dt.date != today) return@mapNotNull null
        val sep = when {
            "→" in item.text -> "→"
            "->" in item.text -> "->"
            else -> return@mapNotNull null
        }
        val parts = item.text.split(sep, limit = 2).map { it.trim() }
        if (parts.size < 2 || parts[0].isBlank() || parts[1].isBlank()) return@mapNotNull null
        BusCandidate(
            origin = parts[0],
            destination = parts[1],
            departureMinuteOfDay = dt.hour * 60 + dt.minute,
            departureTimeText = campusClockText(item.until),
            departureEpochMs = item.until,
        )
    }

    /** Converts today's booked venue [TimedReminder] entries into [VenueCandidate]s. */
    fun venuesFromTimedReminders(
        reminders: List<TimedReminder>,
        today: LocalDate,
        nowEpochMs: Long,
    ): List<VenueCandidate> = reminders.mapNotNull { item ->
        if (item.route != "venue" || item.until <= nowEpochMs) return@mapNotNull null
        val dt = campusDateTimeOf(item.until)
        if (dt.date != today) return@mapNotNull null
        val venueName = item.title.trim().replace(LEADING_CLOCK_PREFIX, "").ifBlank { "体育场馆" }
        val courtLabel = item.text.trim()
            .removePrefix("半小时后开始，")
            .removePrefix("半小时后开始,")
            .removePrefix("半小时后开始")
            .trim()
        val startMinute = dt.hour * 60 + dt.minute
        VenueCandidate(
            venueName = venueName,
            courtLabel = courtLabel,
            slotText = "${formatHm(startMinute)} 入场",
            startMinuteOfDay = startMinute,
            endMinuteOfDay = (startMinute + 60).coerceAtMost(24 * 60 - 1),
            startEpochMs = item.until,
        )
    }

    private val LEADING_CLOCK_PREFIX = Regex("^\\d{1,2}:\\d{2}\\s+")

    /**
     * Converts a local [LibraryBookingTimer] with a trusted deadline into a LiveView snapshot.
     * External bookings without a known deadline (`deadlineEpochMs == null`) return null so we
     * never fabricate a fake countdown on the lock screen or status bar capsule.
     */
    fun fromLibraryTimer(timer: LibraryBookingTimer?, nowEpochMs: Long): Snapshot.LibrarySeat? {
        val current = timer ?: return null
        val deadline = current.deadlineEpochMs ?: return null
        val remainingMs = deadline - nowEpochMs
        if (remainingMs <= 0L) return null
        val remainingSeconds = (remainingMs + 999L) / 1000L
        val mode = when (current.kind) {
            LibraryCountdownKind.CHECK_IN -> LibraryMode.CHECK_IN
            LibraryCountdownKind.LEAVE -> LibraryMode.AWAY
        }
        val totalSeconds = when (mode) {
            LibraryMode.CHECK_IN -> LibraryCountdownRules.CHECK_IN_WINDOW_MINUTES * 60L
            LibraryMode.AWAY -> {
                val baseMin = LibraryCountdownRules.leaveDurationMinutes(
                    LibraryCountdownRules.campusMinuteOfDay(current.observedAtEpochMs),
                )
                maxOf(baseMin * 60L, remainingSeconds)
            }
        }
        val seat = current.seatId.trim()
        if (seat.isBlank()) return null
        return Snapshot.LibrarySeat(
            seatLabel = seat,
            areaName = current.area.orEmpty().trim(),
            mode = mode,
            remainingSeconds = remainingSeconds,
            totalSeconds = totalSeconds,
            deadlineEpochMs = deadline,
        )
    }

    /**
     * Resolves what should appear on the live activity surface.
     * Priority: SportsRun > LibrarySeat > ShuttleBus > UpcomingExam > VenueBooking > NextClass.
     */
    fun resolve(
        isDemoOrGuest: Boolean,
        nowMinuteOfDay: Int,
        classes: List<ClassCandidate>,
        activeRun: Snapshot.SportsRun? = null,
        librarySeat: Snapshot.LibrarySeat? = null,
        buses: List<BusCandidate> = emptyList(),
        exams: List<ExamCandidate> = emptyList(),
        showExamPlace: Boolean = true,
        venues: List<VenueCandidate> = emptyList(),
    ): Snapshot {
        if (isDemoOrGuest) return Snapshot.None
        if (activeRun != null && activeRun.elapsedSeconds >= 0L) return activeRun
        if (librarySeat != null && librarySeat.seatLabel.isNotBlank() && librarySeat.remainingSeconds > 0L) {
            return librarySeat
        }

        val bus = buses
            .filter { it.origin.isNotBlank() && it.destination.isNotBlank() }
            .sortedBy { it.departureMinuteOfDay }
            .firstOrNull { nowMinuteOfDay in (it.departureMinuteOfDay - BUS_LEAD_MINUTES) until it.departureMinuteOfDay }
        if (bus != null) {
            val remaining = (bus.departureMinuteOfDay - nowMinuteOfDay).coerceAtLeast(0)
            return Snapshot.ShuttleBus(
                origin = bus.origin.trim(),
                destination = bus.destination.trim(),
                departureTimeText = bus.departureTimeText.ifBlank { formatHm(bus.departureMinuteOfDay) },
                remainingMinutes = remaining,
                departureEpochMs = bus.departureEpochMs,
            )
        }

        val exam = exams
            .filter { it.courseName.isNotBlank() }
            .sortedBy { it.startMinuteOfDay }
            .firstOrNull { nowMinuteOfDay in (it.startMinuteOfDay - EXAM_LEAD_MINUTES) until it.startMinuteOfDay }
        if (exam != null) {
            val remaining = (exam.startMinuteOfDay - nowMinuteOfDay).coerceAtLeast(0)
            return Snapshot.UpcomingExam(
                courseName = exam.courseName.trim(),
                location = exam.location.trim(),
                seatNumber = exam.seatNumber.trim(),
                showExamPlace = showExamPlace,
                remainingMinutes = remaining,
                startEpochMs = exam.startEpochMs,
            )
        }

        val venue = venues
            .filter { it.venueName.isNotBlank() && it.endMinuteOfDay > it.startMinuteOfDay }
            .sortedBy { it.startMinuteOfDay }
            .firstOrNull { nowMinuteOfDay in (it.startMinuteOfDay - VENUE_LEAD_MINUTES) until it.startMinuteOfDay }
        if (venue != null) {
            val remaining = (venue.startMinuteOfDay - nowMinuteOfDay).coerceAtLeast(0)
            return Snapshot.VenueBooking(
                venueName = venue.venueName.trim(),
                courtLabel = venue.courtLabel.trim(),
                slotText = venue.slotText.ifBlank { "${formatHm(venue.startMinuteOfDay)}-${formatHm(venue.endMinuteOfDay)}" },
                remainingMinutes = remaining,
                startEpochMs = venue.startEpochMs,
            )
        }

        val sortedClasses = classes
            .filter { it.courseName.isNotBlank() && it.endMinuteOfDay > it.startMinuteOfDay }
            .sortedWith(compareBy<ClassCandidate> { it.startMinuteOfDay }.thenBy { it.endMinuteOfDay })

        val ongoing = sortedClasses.firstOrNull { nowMinuteOfDay in it.startMinuteOfDay until it.endMinuteOfDay }
        val active = ongoing ?: sortedClasses.firstOrNull { candidate ->
            nowMinuteOfDay in (candidate.startMinuteOfDay - NEXT_CLASS_LEAD_MINUTES) until candidate.endMinuteOfDay
        } ?: return Snapshot.None

        val inProgress = nowMinuteOfDay >= active.startMinuteOfDay
        val remaining = if (inProgress) {
            (active.endMinuteOfDay - nowMinuteOfDay).coerceAtLeast(0)
        } else {
            (active.startMinuteOfDay - nowMinuteOfDay).coerceAtLeast(0)
        }

        val activeRoomNorm = normalizedRoom(active.location)
        var previousLocation: String? = null
        var previousEndMinuteOfDay: Int? = null
        var sameRoomBackToBack = false
        var walkHintText = active.walkHintText.trim()
        var followingCrossRoomCourse: String? = null
        var followingCrossRoomLocation: String? = null
        var followingStartMinuteOfDay: Int? = null

        if (!inProgress) {
            val prev = sortedClasses
                .filter { it.endMinuteOfDay <= nowMinuteOfDay && (active.startMinuteOfDay - it.endMinuteOfDay) in 0..CROSS_ROOM_BREAK_MAX_MINUTES }
                .maxByOrNull { it.endMinuteOfDay }
            if (prev != null && prev.location.isNotBlank() && active.location.isNotBlank()) {
                if (normalizedRoom(prev.location) != activeRoomNorm) {
                    previousLocation = prev.location.trim()
                    previousEndMinuteOfDay = prev.endMinuteOfDay
                    if (walkHintText.isBlank()) {
                        walkHintText = prev.walkHintText.trim()
                            .ifBlank { estimateWalkHint(previousLocation, active.location) }
                    }
                } else {
                    sameRoomBackToBack = true
                }
            }
        } else if (remaining <= CROSS_ROOM_PREVIEW_MINUTES) {
            val next = sortedClasses
                .filter { it.startMinuteOfDay >= active.endMinuteOfDay && (it.startMinuteOfDay - active.endMinuteOfDay) in 0..CROSS_ROOM_BREAK_MAX_MINUTES }
                .minByOrNull { it.startMinuteOfDay }
            if (next != null && next.location.isNotBlank() && active.location.isNotBlank() &&
                normalizedRoom(next.location) != activeRoomNorm
            ) {
                followingCrossRoomCourse = next.courseName.trim()
                followingCrossRoomLocation = next.location.trim()
                followingStartMinuteOfDay = next.startMinuteOfDay
                walkHintText = next.walkHintText.trim()
                    .ifBlank { estimateWalkHint(active.location, followingCrossRoomLocation) }
            }
        }

        return Snapshot.NextClass(
            courseName = active.courseName.trim(),
            location = active.location.trim(),
            startMinuteOfDay = active.startMinuteOfDay,
            endMinuteOfDay = active.endMinuteOfDay,
            remainingMinutes = remaining,
            inProgress = inProgress,
            timeRangeText = active.timeRangeText.trim(),
            previousLocation = previousLocation,
            previousEndMinuteOfDay = previousEndMinuteOfDay,
            followingCrossRoomCourse = followingCrossRoomCourse,
            followingCrossRoomLocation = followingCrossRoomLocation,
            followingStartMinuteOfDay = followingStartMinuteOfDay,
            sameRoomBackToBack = sameRoomBackToBack,
            walkHintText = walkHintText,
        )
    }

    /** Deduplicates unchanged updates and assigns monotonically increasing sequence numbers. */
    class Sequencer {
        private var lastKey: String? = null
        private var lastId: Int? = null
        private var sequence: Int = 0

        sealed interface Update {
            data object NoChange : Update
            data class Stop(val id: Int) : Update
            data class Publish(val payload: Payload, val stopId: Int? = null) : Update
        }

        fun next(snapshot: Snapshot, nowEpochMs: Long = 0L): Update {
            val (nextId, key) = when (snapshot) {
                Snapshot.None -> null to null
                is Snapshot.NextClass -> CLASS_LIVE_VIEW_ID to buildString {
                    append("c:").append(snapshot.courseName)
                        .append('|').append(snapshot.location)
                        .append('|').append(snapshot.startMinuteOfDay)
                        .append('|').append(snapshot.endMinuteOfDay)
                        .append('|').append(snapshot.remainingMinutes)
                        .append('|').append(snapshot.inProgress)
                        .append('|').append(snapshot.previousLocation.orEmpty())
                        .append('|').append(snapshot.followingCrossRoomLocation.orEmpty())
                        .append('|').append(snapshot.sameRoomBackToBack)
                        .append('|').append(snapshot.walkHintText)
                }
                is Snapshot.SportsRun -> RUN_LIVE_VIEW_ID to
                    "r:${snapshot.elapsedSeconds / 5}|${snapshot.distanceText}|${snapshot.paused}|${snapshot.progressPercent}|${snapshot.paceText}"
                is Snapshot.LibrarySeat -> LIBRARY_LIVE_VIEW_ID to
                    "l:${snapshot.seatLabel}|${snapshot.areaName}|${snapshot.mode}|${snapshot.remainingSeconds / 30}|${snapshot.deadlineEpochMs}"
                is Snapshot.ShuttleBus -> BUS_LIVE_VIEW_ID to
                    "b:${snapshot.origin}|${snapshot.destination}|${snapshot.departureTimeText}|${snapshot.remainingMinutes}"
                is Snapshot.UpcomingExam -> EXAM_LIVE_VIEW_ID to
                    "e:${snapshot.courseName}|${snapshot.location}|${snapshot.seatNumber}|${snapshot.showExamPlace}|${snapshot.remainingMinutes}"
                is Snapshot.VenueBooking -> VENUE_LIVE_VIEW_ID to
                    "v:${snapshot.venueName}|${snapshot.courtLabel}|${snapshot.slotText}|${snapshot.remainingMinutes}"
            }
            if (key == lastKey) return Update.NoChange
            val previousId = lastId
            lastKey = key
            lastId = nextId
            if (snapshot is Snapshot.None) {
                return if (previousId != null) Update.Stop(previousId) else Update.NoChange
            }
            val nextSeq = ++sequence
            val payload = when (snapshot) {
                is Snapshot.NextClass -> buildClassPayload(snapshot, nextSeq, nowEpochMs)
                is Snapshot.SportsRun -> buildRunPayload(snapshot, nextSeq)
                is Snapshot.LibrarySeat -> buildLibraryPayload(snapshot, nextSeq, nowEpochMs)
                is Snapshot.ShuttleBus -> buildBusPayload(snapshot, nextSeq, nowEpochMs)
                is Snapshot.UpcomingExam -> buildExamPayload(snapshot, nextSeq, nowEpochMs)
                is Snapshot.VenueBooking -> buildVenuePayload(snapshot, nextSeq, nowEpochMs)
                Snapshot.None -> error("unreachable")
            }
            val stopId = if (previousId != null && previousId != payload.id) previousId else null
            return Update.Publish(payload, stopId = stopId)
        }

        private fun buildClassPayload(snapshot: Snapshot.NextClass, seq: Int, nowEpochMs: Long): Payload {
            val place = snapshot.location.ifBlank { "查看课表" }
            val countdownEnd = if (nowEpochMs > 0L && snapshot.remainingMinutes > 0) {
                nowEpochMs + snapshot.remainingMinutes * 60_000L
            } else null
            val alive = aliveSecondsFor(snapshot.remainingMinutes * 60L)
            if (snapshot.inProgress) {
                val duration = (snapshot.endMinuteOfDay - snapshot.startMinuteOfDay).coerceAtLeast(1)
                val elapsed = (duration - snapshot.remainingMinutes).coerceIn(0, duration)
                val pct = ((elapsed * 100) / duration).coerceIn(0, 100)
                val content = if (!snapshot.followingCrossRoomLocation.isNullOrBlank()) {
                    listOfNotNull(
                        "即将下课 · 下节需换教室 → ${snapshot.followingCrossRoomLocation}",
                        snapshot.walkHintText.takeIf { it.isNotBlank() },
                    ).joinToString(" · ").take(80)
                } else {
                    "上课中 · 第${pct}% · $place".take(80)
                }
                val badge = "距下课${snapshot.remainingMinutes}分"
                return Payload(
                    id = CLASS_LIVE_VIEW_ID,
                    event = EVENT_SCHEDULE,
                    sequence = seq,
                    title = snapshot.courseName.take(40),
                    content = content,
                    capsuleText = badge,
                    clickUri = "xjtu://schedule",
                    countdownEndMs = countdownEnd,
                    layoutStyle = LAYOUT_PROGRESS,
                    accentColor = COLOR_CRIMSON,
                    progress = pct,
                    badgeText = badge,
                    aliveSeconds = alive,
                )
            }
            if (!snapshot.previousLocation.isNullOrBlank()) {
                val prevEndText = formatHm(snapshot.previousEndMinuteOfDay ?: snapshot.startMinuteOfDay)
                val startText = formatHm(snapshot.startMinuteOfDay)
                val content = listOfNotNull(
                    "${snapshot.remainingMinutes}分钟后上课",
                    snapshot.walkHintText.takeIf { it.isNotBlank() },
                ).joinToString(" · ").take(80)
                return Payload(
                    id = CLASS_LIVE_VIEW_ID,
                    event = EVENT_SCHEDULE,
                    sequence = seq,
                    title = "下节：${snapshot.courseName.take(34)}",
                    content = content,
                    capsuleText = "${snapshot.remainingMinutes}分",
                    clickUri = "xjtu://schedule",
                    countdownEndMs = countdownEnd,
                    layoutStyle = LAYOUT_FLIGHT,
                    accentColor = COLOR_AMBER,
                    flightFirstTitle = "刚结束",
                    flightFirstContent = snapshot.previousLocation.take(16),
                    flightLastTitle = "前往教室",
                    flightLastContent = place.take(16),
                    flightAdditionalText = "$prevEndText 下课 · $startText 上课",
                    badgeText = "跨楼换教室",
                    aliveSeconds = alive,
                )
            }
            val timeRange = snapshot.timeRangeText.ifBlank {
                "${formatHm(snapshot.startMinuteOfDay)}-${formatHm(snapshot.endMinuteOfDay)}"
            }
            val content = if (snapshot.sameRoomBackToBack) {
                "原地连堂 · ${snapshot.remainingMinutes}分钟后上课 · $timeRange"
            } else {
                "${snapshot.remainingMinutes}分钟后上课 · $timeRange"
            }
            val badge = "${snapshot.remainingMinutes}分"
            return Payload(
                id = CLASS_LIVE_VIEW_ID,
                event = EVENT_SCHEDULE,
                sequence = seq,
                title = snapshot.courseName.take(40),
                content = content.take(80),
                capsuleText = badge,
                clickUri = "xjtu://schedule",
                countdownEndMs = countdownEnd,
                layoutStyle = LAYOUT_PICKUP,
                accentColor = COLOR_CRIMSON,
                pickupTitle = if (snapshot.sameRoomBackToBack) "原地连堂" else "上课地点",
                pickupContent = place.take(32),
                badgeText = badge,
                aliveSeconds = alive,
            )
        }

        private fun buildRunPayload(snapshot: Snapshot.SportsRun, seq: Int): Payload {
            val stateLabel = if (snapshot.paused) "已暂停" else "跑步中"
            val mins = snapshot.elapsedSeconds / 60
            val secs = (snapshot.elapsedSeconds % 60).toString().padStart(2, '0')
            val dist = snapshot.distanceText.ifBlank { "0.00 km" }
            val content = listOfNotNull(
                dist,
                "$mins:$secs",
                snapshot.paceText.takeIf { it.isNotBlank() && !snapshot.paused },
                if (snapshot.paused) "已暂停" else null,
            ).joinToString(" · ")
            return Payload(
                id = RUN_LIVE_VIEW_ID,
                event = EVENT_SPORTS,
                sequence = seq,
                title = "校园乐跑 · $stateLabel",
                content = content.take(80),
                capsuleText = "$mins:$secs",
                clickUri = "xjtu://sports",
                paused = snapshot.paused,
                layoutStyle = LAYOUT_PROGRESS,
                accentColor = if (snapshot.paused) COLOR_PAUSED else COLOR_GREEN,
                progress = snapshot.progressPercent?.coerceIn(0, 100) ?: 0,
                badgeText = stateLabel,
            )
        }

        private fun buildLibraryPayload(snapshot: Snapshot.LibrarySeat, seq: Int, nowEpochMs: Long): Payload {
            val remMin = ((snapshot.remainingSeconds + 59L) / 60L).coerceAtLeast(1L)
            val seatDisplay = listOf(snapshot.areaName.trim(), snapshot.seatLabel.trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "已预约座位" }
            val countdownEnd = snapshot.deadlineEpochMs ?: if (nowEpochMs > 0L) {
                nowEpochMs + snapshot.remainingSeconds * 1000L
            } else null
            val alive = aliveSecondsFor(snapshot.remainingSeconds)
            return when (snapshot.mode) {
                LibraryMode.CHECK_IN -> {
                    val badge = "${remMin}分"
                    Payload(
                        id = LIBRARY_LIVE_VIEW_ID,
                        event = EVENT_SCHEDULE,
                        sequence = seq,
                        title = "图书馆座位签到",
                        content = "${remMin}分钟内签到",
                        capsuleText = badge,
                        clickUri = "xjtu://library",
                        countdownEndMs = countdownEnd,
                        layoutStyle = LAYOUT_PICKUP,
                        accentColor = COLOR_BLUE,
                        pickupTitle = "预约座位",
                        pickupContent = seatDisplay.take(32),
                        badgeText = badge,
                        aliveSeconds = alive,
                    )
                }
                LibraryMode.AWAY -> {
                    val total = snapshot.totalSeconds.coerceAtLeast(1L)
                    val pct = ((snapshot.remainingSeconds * 100L) / total).toInt().coerceIn(0, 100)
                    val badge = "暂离${remMin}分"
                    Payload(
                        id = LIBRARY_LIVE_VIEW_ID,
                        event = EVENT_SCHEDULE,
                        sequence = seq,
                        title = "图书馆暂离保座",
                        content = "暂离中 · $seatDisplay".take(80),
                        capsuleText = badge,
                        clickUri = "xjtu://library",
                        countdownEndMs = countdownEnd,
                        layoutStyle = LAYOUT_PROGRESS,
                        accentColor = COLOR_AMBER,
                        progress = pct,
                        badgeText = badge,
                        aliveSeconds = alive,
                    )
                }
            }
        }

        private fun buildBusPayload(snapshot: Snapshot.ShuttleBus, seq: Int, nowEpochMs: Long): Payload {
            val countdownEnd = snapshot.departureEpochMs ?: if (nowEpochMs > 0L && snapshot.remainingMinutes > 0) {
                nowEpochMs + snapshot.remainingMinutes * 60_000L
            } else null
            return Payload(
                id = BUS_LIVE_VIEW_ID,
                event = EVENT_SCHEDULE,
                sequence = seq,
                title = "校车候车提醒",
                content = "${snapshot.remainingMinutes}分钟后发车 · ${snapshot.departureTimeText}".take(80),
                capsuleText = "${snapshot.remainingMinutes}分",
                clickUri = "xjtu://bus",
                countdownEndMs = countdownEnd,
                layoutStyle = LAYOUT_FLIGHT,
                accentColor = COLOR_BLUE,
                flightFirstTitle = "出发",
                flightFirstContent = snapshot.origin.take(16),
                flightLastTitle = "到达",
                flightLastContent = snapshot.destination.take(16),
                flightAdditionalText = "${snapshot.departureTimeText} 发车 · 校园班车",
                badgeText = "${snapshot.remainingMinutes}分后发车",
                aliveSeconds = aliveSecondsFor(snapshot.remainingMinutes * 60L),
            )
        }

        private fun buildExamPayload(snapshot: Snapshot.UpcomingExam, seq: Int, nowEpochMs: Long): Payload {
            val countdownEnd = snapshot.startEpochMs ?: if (nowEpochMs > 0L && snapshot.remainingMinutes > 0) {
                nowEpochMs + snapshot.remainingMinutes * 60_000L
            } else null
            val badge = "${snapshot.remainingMinutes}分"
            val pickupTitle: String
            val pickupContent: String
            if (snapshot.showExamPlace) {
                pickupTitle = "考场与座位"
                pickupContent = listOfNotNull(
                    snapshot.location.trim().takeIf { it.isNotBlank() },
                    snapshot.seatNumber.trim().takeIf { it.isNotBlank() }?.let { "${it}号座" },
                ).joinToString(" · ").ifBlank { "查看考场" }.take(36)
            } else {
                // Strict privacy invariant: neither location nor seatNumber leaks onto the lock screen.
                pickupTitle = "考试安排"
                pickupContent = "请进入应用查看考场"
            }
            return Payload(
                id = EXAM_LIVE_VIEW_ID,
                event = EVENT_SCHEDULE,
                sequence = seq,
                title = "${snapshot.courseName.take(30)} · 考试",
                content = "${snapshot.remainingMinutes}分钟后开考",
                capsuleText = badge,
                clickUri = "xjtu://schedule",
                countdownEndMs = countdownEnd,
                layoutStyle = LAYOUT_PICKUP,
                accentColor = COLOR_CRIMSON,
                pickupTitle = pickupTitle,
                pickupContent = pickupContent,
                badgeText = badge,
                aliveSeconds = aliveSecondsFor(snapshot.remainingMinutes * 60L),
            )
        }

        private fun buildVenuePayload(snapshot: Snapshot.VenueBooking, seq: Int, nowEpochMs: Long): Payload {
            val countdownEnd = snapshot.startEpochMs ?: if (nowEpochMs > 0L && snapshot.remainingMinutes > 0) {
                nowEpochMs + snapshot.remainingMinutes * 60_000L
            } else null
            val badge = "${snapshot.remainingMinutes}分"
            val content = listOfNotNull(
                "${snapshot.remainingMinutes}分钟后入场",
                snapshot.slotText.trim().takeIf { it.isNotBlank() },
            ).joinToString(" · ").take(80)
            val courtDisplay = listOf(snapshot.venueName.trim(), snapshot.courtLabel.trim())
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "已预约场地" }
                .take(36)
            return Payload(
                id = VENUE_LIVE_VIEW_ID,
                event = EVENT_SCHEDULE,
                sequence = seq,
                title = "${snapshot.venueName.take(30)}预约",
                content = content,
                capsuleText = badge,
                clickUri = "xjtu://venue",
                countdownEndMs = countdownEnd,
                layoutStyle = LAYOUT_PICKUP,
                accentColor = COLOR_TEAL,
                pickupTitle = "预约场地",
                pickupContent = courtDisplay,
                badgeText = badge,
                aliveSeconds = aliveSecondsFor(snapshot.remainingMinutes * 60L),
            )
        }

        fun reset() {
            lastKey = null
            lastId = null
        }
    }
}
