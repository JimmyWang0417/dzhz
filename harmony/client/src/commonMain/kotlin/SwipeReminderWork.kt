package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Block
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/** HarmonyOS SwipeReminder WorkScheduler and notification contract (pure KMP for JVM tests). */
internal object SwipeReminderWork {
    /** Distinct from notice (1..2), community (3), campus (4..7), library (10..13), Pidai (20), and WebDAV (21). */
    const val WORK_ID = 22
    const val ALT_WORK_ID = 23
    val WORK_IDS: IntRange = WORK_ID..ALT_WORK_ID
    const val WORK_NAME = "swipe_reminder"

    /** Distinct from Notice (3101), Grades (3102), Balance (3103), Library (3104), Dynamic (3206), Timetable (3300..3302), LMS (3400+), Pidai (3500+). */
    const val NOTICE_ID = 3105

    const val MIN_WORKER_RETRY_DELAY_MS = 30_000L

    fun isEligibleAccount(accountId: String?): Boolean =
        !accountId.isNullOrBlank() && accountId != DEMO_ACCOUNT_ID

    fun nextWorkId(currentId: Int?): Int =
        if (currentId == WORK_ID) ALT_WORK_ID else WORK_ID

    fun seenKey(account: String, block: Block): String = "$account|${block.id}"

    fun triedKey(account: String, block: Block): String = "try|$account|${block.id}"

    fun belongsToAccount(key: String, account: String): Boolean =
        key.startsWith("$account|") || key.startsWith("try|$account|")

    fun shouldSkipFromCachedSwipe(cachedMinute: Int?, block: Block): Boolean =
        cachedMinute != null && block.covers(cachedMinute)

    fun dueBlock(
        blocks: List<Block>,
        nowMinute: Int,
        isDone: (Block) -> Boolean,
        isTried: (Block) -> Boolean,
    ): Block? = blocks.firstOrNull {
        nowMinute in it.askMinute(isTried(it)) until it.endMinute && !isDone(it)
    }

    fun nextAskAtMs(
        today: LocalDate,
        nowMinute: Int,
        blocks: List<Block>,
        isDone: (Block) -> Boolean,
        isTried: (Block) -> Boolean,
    ): Long {
        val minute = blocks
            .filter { it.endMinute > nowMinute && !isDone(it) }
            .minOfOrNull { it.askMinute(isTried(it)) }
        return if (minute != null) {
            campusEpochMsOf(LocalDateTime(today, LocalTime(minute / 60, minute % 60)))
        } else {
            campusEpochMsOf(LocalDateTime(today.plus(1, DateTimeUnit.DAY), LocalTime(0, 5)))
        }
    }

    fun delayMs(targetAtMs: Long, nowMs: Long, minDelayMs: Long = 0L): Long =
        (targetAtMs - nowMs).coerceIn(minDelayMs, Int.MAX_VALUE.toLong())

    fun stillWanted(
        block: Block,
        now: LocalDateTime,
        expectedAccount: String,
        activeAccount: String?,
        enabled: Boolean,
    ): Boolean =
        now.date.toString() == block.date &&
            now.hour * 60 + now.minute < block.endMinute &&
            isEligibleAccount(expectedAccount) &&
            activeAccount == expectedAccount &&
            enabled

    /** Encodes a foreground reconcile plan; disables both alternating slots when [targetId] is null. */
    fun encodeForegroundPlan(targetId: Int?, delayMs: Long, revision: String?): String = buildJsonArray {
        for (id in WORK_IDS) {
            val active = targetId == id && revision != null
            addJsonObject {
                put("id", id)
                put("interval", 0)
                put("enabled", active)
                if (active) {
                    put("batteryNotLow", false)
                    put("delayMs", delayMs.coerceIn(0L, Int.MAX_VALUE.toLong()))
                    put("revision", revision)
                    put("successorId", id xor 1)
                }
            }
        }
    }.toString()

    /** Encodes a single enabled successor task accepted by DeferredSchedule.updateDeferredForWorker. */
    fun encodeSuccessorPlan(successorId: Int, delayMs: Long, revision: String): String {
        require(successorId in WORK_IDS) { "Invalid swipe reminder work id: $successorId" }
        return buildJsonArray {
            addJsonObject {
                put("id", successorId)
                put("interval", 0)
                put("enabled", true)
                put("batteryNotLow", false)
                put("delayMs", delayMs.coerceIn(0L, Int.MAX_VALUE.toLong()))
                put("revision", revision)
                put("successorId", successorId xor 1)
            }
        }.toString()
    }
}
