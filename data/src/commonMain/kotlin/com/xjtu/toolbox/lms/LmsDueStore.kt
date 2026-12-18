package com.xjtu.toolbox.lms

import java.time.Instant
import kotlin.time.toKotlinInstant

/** Keep the JVM entry points and the existing on-disk schema. */
object LmsDueStore {
    const val KEY = LmsDeadlineCache.KEY
    fun load(account: String) = LmsDeadlineCache.load(account)
    fun save(items: List<LmsDue>, account: String) = publishLmsDeadlines(items, account)

    fun mergeDue(
        existing: List<LmsDue>,
        incoming: List<LmsDue>,
        now: Instant = Instant.now(),
    ) = LmsDeadlineCache.mergeDue(existing, incoming, now.toKotlinInstant())
}
