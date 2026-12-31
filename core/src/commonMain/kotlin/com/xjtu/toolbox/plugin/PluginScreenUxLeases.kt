package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.platform.synchronizedBlock

/** Aggregated screen UX state across active foreground plugin leases (`cap.screen_ux`). */
data class ScreenUxState(
    val keepScreenOn: Boolean = false,
    val brightness: Float? = null,
    val sensitiveContent: Boolean = false,
)

/**
 * Tracks per-page-session foreground leases for `cap.screen_ux`.
 *
 * Aggregate rules:
 * - `keepScreenOn`: true if any active lease requests it.
 * - `brightness`: most recently updated non-null brightness clamped to `0.05f..1.0f`.
 * - `sensitiveContent`: true if any active lease requests it.
 */
class PluginScreenUxLeases(
    private val onStateChanged: (ScreenUxState) -> Unit = {},
) {
    private data class LeaseKey(val pluginId: String, val sessionId: String)

    private data class Lease(
        val keepScreenOn: Boolean,
        val brightness: Float?,
        val brightnessOrder: Long,
        val sensitiveContent: Boolean,
    )

    private val lock = Any()
    private val leases = LinkedHashMap<LeaseKey, Lease>()
    private var nextBrightnessOrder: Long = 0L
    private var lastEmittedState = ScreenUxState()
    private val pendingEmissions = ArrayDeque<ScreenUxState>()
    private var delivering = false

    fun acquireOrUpdate(
        pluginId: String,
        sessionId: String,
        keepScreenOn: Boolean? = null,
        brightness: Float? = null,
        sensitiveContent: Boolean? = null,
    ): ScreenUxState {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
        require(sessionId.isNotBlank()) { "sessionId must not be blank" }
        val clampedBrightness = brightness?.let {
            require(!it.isNaN()) { "brightness must not be NaN" }
            it.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        }
        return commitAndDeliver {
            val key = LeaseKey(pluginId, sessionId)
            val existing = leases[key]
            val updatedBrightness = clampedBrightness ?: existing?.brightness
            val updatedBrightnessOrder = if (clampedBrightness != null) {
                ++nextBrightnessOrder
            } else {
                existing?.brightnessOrder ?: 0L
            }
            leases[key] = Lease(
                keepScreenOn = keepScreenOn ?: existing?.keepScreenOn ?: false,
                brightness = updatedBrightness,
                brightnessOrder = updatedBrightnessOrder,
                sensitiveContent = sensitiveContent ?: existing?.sensitiveContent ?: false,
            )
        }
    }

    fun releaseSession(pluginId: String, sessionId: String): ScreenUxState {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
        return commitAndDeliver {
            leases.remove(LeaseKey(pluginId, sessionId))
        }
    }

    fun releasePlugin(pluginId: String): ScreenUxState {
        require(PLUGIN_ID_PATTERN.matches(pluginId)) { "Invalid pluginId: $pluginId" }
        return commitAndDeliver {
            val iterator = leases.entries.iterator()
            while (iterator.hasNext()) {
                if (iterator.next().key.pluginId == pluginId) iterator.remove()
            }
        }
    }

    fun currentState(): ScreenUxState = synchronizedBlock(lock) {
        aggregateLocked()
    }

    private fun aggregateLocked(): ScreenUxState = ScreenUxState(
        keepScreenOn = leases.values.any { it.keepScreenOn },
        brightness = leases.values
            .asSequence()
            .filter { it.brightness != null }
            .maxByOrNull { it.brightnessOrder }
            ?.brightness,
        sensitiveContent = leases.values.any { it.sensitiveContent },
    )

    private fun commitAndDeliver(mutate: () -> Unit): ScreenUxState {
        var shouldDeliver = false
        val next = synchronizedBlock(lock) {
            mutate()
            val aggregated = aggregateLocked()
            if (aggregated != lastEmittedState) {
                lastEmittedState = aggregated
                pendingEmissions.addLast(aggregated)
            }
            if (pendingEmissions.isNotEmpty() && !delivering) {
                delivering = true
                shouldDeliver = true
            }
            aggregated
        }
        if (shouldDeliver) drainEmissions()
        return next
    }

    private fun drainEmissions() {
        var firstFailure: Throwable? = null
        var finished = false
        try {
            while (true) {
                val next = synchronizedBlock(lock) {
                    if (pendingEmissions.isEmpty()) {
                        delivering = false
                        finished = true
                        null
                    } else {
                        pendingEmissions.removeFirst()
                    }
                } ?: break
                try {
                    onStateChanged(next)
                } catch (t: Throwable) {
                    if (firstFailure == null) {
                        firstFailure = t
                    } else if (t !== firstFailure) {
                        firstFailure.addSuppressed(t)
                    }
                }
            }
        } finally {
            if (!finished) {
                synchronizedBlock(lock) { delivering = false }
            }
        }
        firstFailure?.let { throw it }
    }

    companion object {
        const val MIN_BRIGHTNESS: Float = 0.05f
        const val MAX_BRIGHTNESS: Float = 1.0f
    }
}
