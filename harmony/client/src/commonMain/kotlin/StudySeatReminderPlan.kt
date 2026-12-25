package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.emptyroom.StudySeatRules
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Pure-KMP planner that merges the active "我坐这儿" ([StudySeat]) reminder into
 * HarmonyOS's full-snapshot `localReminderSync` payload (`0x700000..0x7fffff`).
 *
 * Sharing the existing local reminder snapshot avoids allocating a new WorkScheduler
 * task ID (leaving 1..2, 3, 4..7, 10..13, 20, 21 untouched) and guarantees pending
 * timers plus active notifications are cancelled atomically on clear or account switch.
 */
internal object StudySeatReminderPlan {
    const val MIN_SLOT_ID = 0x700000
    const val MAX_SLOT_ID = 0x7fffff
    const val BASE_SLOT_ID = 0x7fff00
    const val CLICK_URI = "xjtu://empty_room"
    const val DELIVERED_KEY = "study_seat_delivered"

    data class Entry(
        val id: Int,
        val key: String,
        val deadlineMs: Long,
        val title: String,
        val text: String,
        val clickUri: String,
        val delivered: Boolean,
    )

    data class MergedBatch(
        val payload: String,
        val seatSlotId: Int?,
        val seatKey: String?,
        val entry: Entry?,
    )

    /** Opaque 64-hex digest identity (required by `PluginNotice.ets` local reminder validation). */
    fun identityKey(account: String?, seat: StudySeat, digest: (String) -> String): String =
        digest(
            Json.encodeToString(
                listOf("study_seat", account.orEmpty(), seat.room, seat.date, seat.untilMinute?.toString().orEmpty()),
            ),
        )

    /** Epoch millis when the seat's next class starts (notification should disappear then). */
    fun expiryMs(seat: StudySeat?, now: LocalDateTime): Long? {
        if (seat == null || !StudySeatRules.isCurrent(seat, now)) return null
        val until = seat.untilMinute ?: return null
        return campusEpochMsOf(LocalDateTime(LocalDate.parse(seat.date), LocalTime(until / 60, until % 60)))
    }

    /**
     * Builds the local reminder entry for [seat], or null if it should not be present.
     *
     * Seats marked after `until - LEAD_MIN` (`reminded == true` without a delivery receipt)
     * are omitted so they neither publish retroactively nor pollute OS receipts.
     */
    fun entryFor(
        account: String?,
        seat: StudySeat?,
        now: LocalDateTime,
        deliveredKeys: Set<String>,
        reservedIds: Set<Int>,
        digest: (String) -> String,
    ): Entry? {
        if (account == DEMO_ACCOUNT_ID || seat == null || !seat.remind) return null
        if (!StudySeatRules.isCurrent(seat, now)) return null
        val until = seat.untilMinute ?: return null
        val key = identityKey(account, seat, digest)
        val hasReceipt = key in deliveredKeys
        if (seat.reminded && !hasReceipt) return null
        val at = (until - StudySeatRules.LEAD_MIN).coerceAtLeast(0)
        val fireAt = LocalDateTime(LocalDate.parse(seat.date), LocalTime(at / 60, at % 60))
        val deadlineMs = campusEpochMsOf(fireAt)
        val nowMs = campusEpochMsOf(now)
        // Use the scheduled fire time while waiting so the countdown text reads "还有 10 分钟"
        // when the OS timer fires and stays stable across unrelated SelfTodo snapshot syncs.
        val textNow = if (nowMs < deadlineMs) fireAt else now
        val (title, text) = StudySeatRules.reminderText(seat, textNow)
        val slot = allocateSlot(reservedIds) ?: return null
        return Entry(
            id = slot,
            key = key,
            deadlineMs = deadlineMs,
            title = title,
            text = text,
            clickUri = CLICK_URI,
            delivered = seat.reminded || hasReceipt,
        )
    }

    private fun allocateSlot(reservedIds: Set<Int>): Int? {
        val span = MAX_SLOT_ID - MIN_SLOT_ID + 1
        var offset = BASE_SLOT_ID - MIN_SLOT_ID
        repeat(span) {
            val candidate = MIN_SLOT_ID + offset
            if (candidate !in reservedIds) return candidate
            offset = (offset + 1) % span
        }
        return null
    }

    /** Appends the [seat] entry (when applicable) to an existing `localReminderSync` JSON array. */
    fun mergeSnapshot(
        todoPayloadJson: String,
        account: String?,
        seat: StudySeat?,
        now: LocalDateTime,
        deliveredKeys: Set<String>,
        digest: (String) -> String,
    ): MergedBatch {
        val baseArray: JsonArray = if (todoPayloadJson.isBlank()) {
            JsonArray(emptyList())
        } else {
            Json.parseToJsonElement(todoPayloadJson).jsonArray
        }
        val reservedIds = mutableSetOf<Int>()
        val existingKeys = mutableSetOf<String>()
        for (element in baseArray) {
            val obj = element.jsonObject
            obj["id"]?.jsonPrimitive?.intOrNull?.let(reservedIds::add)
            obj["key"]?.jsonPrimitive?.content?.let(existingKeys::add)
        }
        val entry = entryFor(account, seat, now, deliveredKeys, reservedIds, digest)
        if (entry == null || entry.key in existingKeys) {
            val payload = if (todoPayloadJson.isBlank()) "[]" else todoPayloadJson
            return MergedBatch(payload = payload, seatSlotId = null, seatKey = null, entry = null)
        }
        val merged = buildJsonArray {
            for (element in baseArray) add(element)
            addJsonObject {
                put("id", entry.id)
                put("key", entry.key)
                put("deadlineMs", entry.deadlineMs)
                put("title", entry.title)
                put("text", entry.text)
                put("clickUri", entry.clickUri)
                put("delivered", entry.delivered)
            }
        }.toString()
        return MergedBatch(payload = merged, seatSlotId = entry.id, seatKey = entry.key, entry = entry)
    }

    /**
     * Strips [seatSlotId] out of the `localReminderSync` reply so `SelfTodoReminderBatch`
     * only sees its own slots, invoking [onSeatDelivered] when the OS confirmed delivery.
     */
    fun stripSeatSlot(
        resultJson: String,
        seatSlotId: Int?,
        onSeatDelivered: () -> Unit,
    ): String {
        if (seatSlotId == null) return resultJson
        val root = Json.parseToJsonElement(resultJson).jsonObject
        val delivered = root["delivered"]?.jsonArray ?: return resultJson
        var hit = false
        val remaining = buildJsonArray {
            for (element in delivered) {
                val id = element.jsonPrimitive.intOrNull
                if (id == seatSlotId) {
                    hit = true
                } else {
                    add(element)
                }
            }
        }
        if (hit) onSeatDelivered()
        if (!hit) return resultJson
        val updated = buildJsonObject {
            for ((key, value) in root) {
                if (key == "delivered") put(key, remaining) else put(key, value)
            }
        }
        return updated.toString()
    }

    /** Next wake instant (epoch millis) to deliver or expire [entry], or null when idle. */
    fun nextWakeMs(entry: Entry?, seat: StudySeat?, now: LocalDateTime): Long? {
        if (entry == null) return null
        val nowMs = campusEpochMsOf(now)
        if (!entry.delivered && entry.deadlineMs > nowMs) return entry.deadlineMs
        return expiryMs(seat, now)?.takeIf { it > nowMs }
    }
}
