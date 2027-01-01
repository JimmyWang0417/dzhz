package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.liveview.CampusLiveActivityPolicy
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Thin HarmonyOS host binder for `@kit.LiveViewKit`.
 * All eligibility, priority, deduplication, and sequence rules stay in [CampusLiveActivityPolicy].
 */
internal object HarmonyLiveView {
    private val lock = Any()
    private val sequencer = CampusLiveActivityPolicy.Sequencer()

    private suspend fun call(operation: String, value: String, body: String? = null): String =
        try {
            Host.call(operation, value, body)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            "unavailable"
        }

    suspend fun sync(snapshot: CampusLiveActivityPolicy.Snapshot, nowEpochMs: Long = 0L): String {
        val update = synchronizedBlock(lock) { sequencer.next(snapshot, nowEpochMs) }
        return when (update) {
            CampusLiveActivityPolicy.Sequencer.Update.NoChange -> "noop"
            is CampusLiveActivityPolicy.Sequencer.Update.Stop -> {
                call("liveViewStop", update.id.toString())
            }
            is CampusLiveActivityPolicy.Sequencer.Update.Publish -> {
                update.stopId?.let { oldId ->
                    call("liveViewStop", oldId.toString())
                }
                val payload = update.payload
                val json = buildJsonObject {
                    put("id", payload.id)
                    put("event", payload.event)
                    put("sequence", payload.sequence)
                    put("title", payload.title)
                    put("content", payload.content)
                    put("capsuleText", payload.capsuleText)
                    put("clickUri", payload.clickUri)
                    payload.countdownEndMs?.let { put("countdownEndMs", it) }
                    put("paused", payload.paused)
                    put("layoutStyle", payload.layoutStyle)
                    payload.accentColor?.let { put("accentColor", it) }
                    payload.progress?.let { put("progress", it) }
                    payload.pickupTitle?.let { put("pickupTitle", it) }
                    payload.pickupContent?.let { put("pickupContent", it) }
                    payload.flightFirstTitle?.let { put("flightFirstTitle", it) }
                    payload.flightFirstContent?.let { put("flightFirstContent", it) }
                    payload.flightLastTitle?.let { put("flightLastTitle", it) }
                    payload.flightLastContent?.let { put("flightLastContent", it) }
                    payload.flightAdditionalText?.let { put("flightAdditionalText", it) }
                    payload.badgeText?.let { put("badgeText", it) }
                    payload.aliveSeconds?.let { put("aliveSeconds", it) }
                }.toString()
                call("liveViewSync", "", json)
            }
        }
    }

    suspend fun clear() {
        synchronizedBlock(lock) { sequencer.reset() }
        for (id in CampusLiveActivityPolicy.ALL_LIVE_VIEW_IDS) {
            call("liveViewStop", id.toString())
        }
    }

    fun clearNonBlocking() {
        synchronizedBlock(lock) { sequencer.reset() }
        for (id in CampusLiveActivityPolicy.ALL_LIVE_VIEW_IDS) {
            Host.post("liveViewStop", id.toString())
        }
    }
}
