package com.xjtu.toolbox.diagnostics

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock

/** Shared preference store name for H22e-compliant local diagnostics settings. */
const val DIAGNOSTICS_PREFS_STORE = "diagnostics_preferences"

// The preferences screen and the crash handler can use separate store instances.
internal val crashLogLock = Any()

/**
 * Platform-neutral local diagnostics preferences.
 *
 * Privacy-first defaults:
 * - Local crash diagnostic recording is **OFF by default**.
 * - Turning recording off optionally wipes any previously stored local crash entries.
 * - Never reads device serials and never uploads diagnostics automatically.
 */
class DiagnosticsPreferences(
    private val store: KeyValueStore = keyValueStore(DIAGNOSTICS_PREFS_STORE),
) {
    /** Whether local redacted crash diagnostic recording is enabled. Defaults to `false`. */
    val localCrashLogEnabled: Boolean
        get() = store.getString(KEY_LOCAL_CRASH_LOG_ENABLED) == "true"

    /**
     * Updates whether local crash diagnostics may be written to disk.
     *
     * When disabling (`enabled == false`) and [crashLogStore] is provided, existing local entries
     * are cleared only after the disabled preference is persisted durably.
     * Returns `true` when the preference (and optional clear) succeeded.
     */
    fun setLocalCrashLogEnabled(
        enabled: Boolean,
        crashLogStore: LocalCrashLogStore? = null,
    ): Boolean = synchronizedBlock(crashLogLock) {
        val saved = runCatching {
            store.putStringDurably(KEY_LOCAL_CRASH_LOG_ENABLED, enabled.toString())
        }.isSuccess
        saved && (enabled || crashLogStore == null || crashLogStore.clearLocked())
    }

    private companion object {
        const val KEY_LOCAL_CRASH_LOG_ENABLED = "local_crash_log_enabled"
    }
}
