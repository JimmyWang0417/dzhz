package com.xjtu.toolbox.notification

import com.xjtu.toolbox.library.MyBookingInfo
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.serialization.Serializable

/** Stored only in the account's private partition. No action URLs or credentials enter a scheduled task. */
@Serializable
data class LibraryReminderDeadline(
    val action: String,
    val attempt: Int,
    val dueAt: Long,
    val generation: Int,
    val activatedAt: Long,
    val revision: String,
    val seat: String,
    val area: String,
    val campusDate: String,
    val complete: Boolean = false,
    val failures: Int = 0,
    val alternate: Boolean = false,
) {
    // Alternate ids so finishing this invocation cannot cancel its successor.
    val id: Int get() = (if (action == LibraryReminderPlan.CHECK_IN) 10 else 12) + if (alternate) 1 else 0

    val successorId: Int get() = id xor 1

    fun due(id: Int, now: Long) = !complete && this.id == id && now >= dueAt

    fun matches(booking: MyBookingInfo, now: Long): Boolean =
        seat == booking.seatId.orEmpty().trim() && area == booking.area.orEmpty().trim() &&
            campusDate == campusDateTimeOf(now).date.toString()

    fun advance(next: LibraryReminderPlan.Check?, now: Long, revision: String): LibraryReminderDeadline {
        if (next == null) return copy(complete = true, revision = revision)
        require(next.action == action && next.attempt == attempt + 1)
        return copy(attempt = next.attempt, dueAt = now + next.delayMinutes * 60_000, revision = revision,
            failures = 0, alternate = !alternate)
    }

    fun retry(now: Long, revision: String): LibraryReminderDeadline {
        if (failures >= LibraryReminderPlan.MAX_ERROR_RETRIES) return copy(complete = true, revision = revision)
        val delay = (failures + 1) * LibraryReminderPlan.BACKOFF_SECONDS * 1000
        return copy(dueAt = now + delay, revision = revision, failures = failures + 1, alternate = !alternate)
    }

    companion object {
        val ids = 10..13
        const val NOTICE_ID = 3104

        fun observe(
            previous: LibraryReminderDeadline?, first: LibraryReminderPlan.Check,
            generation: Int, activatedAt: Long, now: Long, booking: MyBookingInfo, revision: () -> String,
        ): LibraryReminderDeadline {
            if (previous != null && previous.generation == generation && previous.activatedAt == activatedAt &&
                previous.action == first.action && previous.matches(booking, now)) return previous
            return LibraryReminderDeadline(first.action, 1, now + first.delayMinutes * 60_000,
                generation, activatedAt, revision(), booking.seatId.orEmpty().trim(), booking.area.orEmpty().trim(),
                campusDateTimeOf(now).date.toString())
        }
    }
}
