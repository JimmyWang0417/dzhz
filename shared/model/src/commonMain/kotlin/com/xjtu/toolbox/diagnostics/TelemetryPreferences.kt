package com.xjtu.toolbox.diagnostics

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/** Shared preference store name for opt-in telemetry preferences. */
const val TELEMETRY_PREFS_STORE = "telemetry_preferences"

/**
 * Matches Android's `TelemetryRecorder.isAvailable` gate: telemetry is only available when a
 * backend endpoint is configured and the build is not a plain local debug build.
 */
fun telemetryAvailableFor(
    debug: Boolean,
    preview: Boolean,
    endpoint: String?,
): Boolean = !endpoint.isNullOrBlank() && (!debug || preview)

/**
 * Platform-neutral, H22e-compliant telemetry opt-in preference store.
 *
 * Invariants:
 * - **Default OFF**: [isOptedIn] and [isEnabled] default to `false`.
 * - **Availability gated**: the toggle is only exposed when [isAvailable] is `true`, and
 *   [setOptIn] refuses to turn opt-in on when no endpoint/capability is configured.
 * - **No side effects**: never generates device identifiers, reads serials, or auto-uploads.
 */
class TelemetryPreferences(
    private val store: KeyValueStore = keyValueStore(TELEMETRY_PREFS_STORE),
    private val debug: Boolean = false,
    private val preview: Boolean = false,
    private val endpoint: String? = null,
) {
    /** Whether telemetry can be offered on this build/host configuration. */
    val isAvailable: Boolean
        get() = telemetryAvailableFor(debug = debug, preview = preview, endpoint = endpoint)

    /** Persisted explicit user opt-in flag. Always defaults to `false`. */
    val isOptedIn: Boolean
        get() = store.getString(KEY_OPT_IN) == "true"

    /** Effective telemetry state: requires both [isAvailable] and explicit [isOptedIn]. */
    val isEnabled: Boolean
        get() = isAvailable && isOptedIn

    /**
     * Persists the user's explicit telemetry choice.
     *
     * Enabling when [isAvailable] is `false` is rejected (returns `false`) without modifying
     * persisted state. Disabling is always permitted so consent can be revoked even if the
     * endpoint is later removed.
     */
    fun setOptIn(enabled: Boolean): Boolean {
        if (enabled && !isAvailable) return false
        return runCatching {
            store.putStringDurably(KEY_OPT_IN, enabled.toString())
        }.isSuccess
    }

    private companion object {
        const val KEY_OPT_IN = "opt_in"
    }
}
