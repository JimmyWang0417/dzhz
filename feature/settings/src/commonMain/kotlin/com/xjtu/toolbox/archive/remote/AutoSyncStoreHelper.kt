package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/** 自动同步选项、连接验证状态、熔断退避与最近结果（全部落在非导出配置仓）。 */
data class AutoSyncState(
    val options: SyncOptions = SyncOptions(),
    val pausedAuth: Boolean = false,
    val consecutiveFailures: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val lastAtMs: Long = 0L,
    val lastRev: Long = 0L,
    val lastStatus: String = "",
    val pendingConfirmReason: String = "",
    val testedDest: String = "",
)

internal const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
internal const val KEY_AUTO_SYNC_INTERVAL_MINUTES = "auto_sync_interval_minutes"
internal const val KEY_AUTO_SYNC_WIFI_ONLY = "auto_sync_wifi_only"
internal const val KEY_AUTO_SYNC_SESSIONS = "auto_sync_sessions"
internal const val KEY_AUTO_SYNC_MEDIA = "auto_sync_media"
internal const val KEY_AUTO_SYNC_PROFILE = "auto_sync_profile"
internal const val KEY_AUTO_SYNC_PAUSED_AUTH = "auto_sync_paused_auth"
internal const val KEY_AUTO_SYNC_CONSECUTIVE_FAILURES = "auto_sync_consecutive_failures"
internal const val KEY_AUTO_SYNC_NEXT_RETRY_AT_MS = "auto_sync_next_retry_at_ms"
internal const val KEY_AUTO_SYNC_LAST_AT_MS = "auto_sync_last_at_ms"
internal const val KEY_AUTO_SYNC_LAST_REV = "auto_sync_last_rev"
internal const val KEY_AUTO_SYNC_LAST_STATUS = "auto_sync_last_status"
internal const val KEY_AUTO_SYNC_PENDING_CONFIRM = "auto_sync_pending_confirm"
internal const val KEY_AUTO_SYNC_TESTED_DEST = "auto_sync_tested_dest"

internal const val MAX_AUTO_SYNC_BACKOFF_MS: Long = 60L * 60_000L

private val AUTO_SYNC_BACKOFF_STEPS_MS = longArrayOf(
    60_000L,
    5L * 60_000L,
    15L * 60_000L,
    MAX_AUTO_SYNC_BACKOFF_MS,
)

internal val AUTO_SYNC_PAUSE_BACKOFF_KEYS = listOf(
    KEY_AUTO_SYNC_PAUSED_AUTH,
    KEY_AUTO_SYNC_CONSECUTIVE_FAILURES,
    KEY_AUTO_SYNC_NEXT_RETRY_AT_MS,
)

internal val AUTO_SYNC_RESET_ON_DEST_CHANGE_KEYS = listOf(
    KEY_AUTO_SYNC_TESTED_DEST,
    KEY_AUTO_SYNC_LAST_REV,
    KEY_AUTO_SYNC_LAST_AT_MS,
    KEY_AUTO_SYNC_LAST_STATUS,
    KEY_AUTO_SYNC_PENDING_CONFIRM,
    KEY_AUTO_SYNC_ENABLED,
) + AUTO_SYNC_PAUSE_BACKOFF_KEYS

internal val AUTO_SYNC_ALL_KEYS = listOf(
    KEY_AUTO_SYNC_ENABLED,
    KEY_AUTO_SYNC_INTERVAL_MINUTES,
    KEY_AUTO_SYNC_WIFI_ONLY,
    KEY_AUTO_SYNC_SESSIONS,
    KEY_AUTO_SYNC_MEDIA,
    KEY_AUTO_SYNC_PROFILE,
    KEY_AUTO_SYNC_PAUSED_AUTH,
    KEY_AUTO_SYNC_CONSECUTIVE_FAILURES,
    KEY_AUTO_SYNC_NEXT_RETRY_AT_MS,
    KEY_AUTO_SYNC_LAST_AT_MS,
    KEY_AUTO_SYNC_LAST_REV,
    KEY_AUTO_SYNC_LAST_STATUS,
    KEY_AUTO_SYNC_PENDING_CONFIRM,
    KEY_AUTO_SYNC_TESTED_DEST,
)

/** 计算第 [consecutiveFailures] 次失败对应的指数退避（1m → 5m → 15m → 1h，上限 1h）。 */
internal fun autoSyncBackoffMs(consecutiveFailures: Int): Long {
    if (consecutiveFailures <= 0) return 0L
    val index = (consecutiveFailures - 1).coerceAtMost(AUTO_SYNC_BACKOFF_STEPS_MS.lastIndex)
    return AUTO_SYNC_BACKOFF_STEPS_MS[index]
}

internal fun loadAutoSyncStateFrom(store: KeyValueStore): AutoSyncState {
    val defaults = SyncOptions()
    val options = SyncOptions(
        enabled = store.readBool(KEY_AUTO_SYNC_ENABLED, defaults.enabled),
        intervalMinutes = store.getString(KEY_AUTO_SYNC_INTERVAL_MINUTES)?.toIntOrNull() ?: defaults.intervalMinutes,
        wifiOnly = store.readBool(KEY_AUTO_SYNC_WIFI_ONLY, defaults.wifiOnly),
        syncSessions = store.readBool(KEY_AUTO_SYNC_SESSIONS, defaults.syncSessions),
        syncMedia = store.readBool(KEY_AUTO_SYNC_MEDIA, defaults.syncMedia),
        syncProfile = store.readBool(KEY_AUTO_SYNC_PROFILE, defaults.syncProfile),
    )
    return AutoSyncState(
        options = options,
        pausedAuth = store.readBool(KEY_AUTO_SYNC_PAUSED_AUTH, false),
        consecutiveFailures = store.getString(KEY_AUTO_SYNC_CONSECUTIVE_FAILURES)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        nextRetryAtMs = store.getString(KEY_AUTO_SYNC_NEXT_RETRY_AT_MS)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        lastAtMs = store.getString(KEY_AUTO_SYNC_LAST_AT_MS)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        lastRev = store.getString(KEY_AUTO_SYNC_LAST_REV)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L,
        lastStatus = store.getString(KEY_AUTO_SYNC_LAST_STATUS).orEmpty(),
        pendingConfirmReason = store.getString(KEY_AUTO_SYNC_PENDING_CONFIRM).orEmpty(),
        testedDest = store.getString(KEY_AUTO_SYNC_TESTED_DEST).orEmpty(),
    )
}

internal fun saveAutoSyncOptionsTo(store: KeyValueStore, options: SyncOptions) {
    store.putStringDurably(KEY_AUTO_SYNC_ENABLED, options.enabled.toString())
    store.putStringDurably(KEY_AUTO_SYNC_INTERVAL_MINUTES, options.intervalMinutes.toString())
    store.putStringDurably(KEY_AUTO_SYNC_WIFI_ONLY, options.wifiOnly.toString())
    store.putStringDurably(KEY_AUTO_SYNC_SESSIONS, options.syncSessions.toString())
    store.putStringDurably(KEY_AUTO_SYNC_MEDIA, options.syncMedia.toString())
    store.putStringDurably(KEY_AUTO_SYNC_PROFILE, options.syncProfile.toString())
}

internal fun clearAutoSyncPauseIn(store: KeyValueStore) {
    AUTO_SYNC_PAUSE_BACKOFF_KEYS.forEach { store.remove(it) }
}

internal fun recordAutoSyncOutcomeTo(store: KeyValueStore, outcome: SyncOutcome, nowMs: Long) {
    val strings = SettingsStrings.current
    val safeNow = nowMs.coerceAtLeast(0L)
    when (outcome) {
        is SyncOutcome.Synced -> recordSuccess(
            store,
            safeNow,
            outcome.rev,
            outcome.summary.ifBlank { strings.autoSyncStatusSynced(outcome.rev) },
        )
        is SyncOutcome.UpToDate -> recordSuccess(
            store,
            safeNow,
            outcome.rev,
            strings.webdavOutcomeUpToDate(outcome.rev),
        )
        is SyncOutcome.NeedsConfirmation -> {
            val reason = outcome.reason.ifBlank { strings.autoSyncStatusConfirmDeletes(outcome.deletedKeysCount) }
            store.putStringDurably(KEY_AUTO_SYNC_LAST_AT_MS, safeNow.toString())
            store.putStringDurably(KEY_AUTO_SYNC_PENDING_CONFIRM, reason)
            store.putStringDurably(KEY_AUTO_SYNC_LAST_STATUS, reason)
            clearAutoSyncPauseIn(store)
        }
        is SyncOutcome.PausedAuthError -> {
            store.putStringDurably(KEY_AUTO_SYNC_PAUSED_AUTH, "true")
            store.putStringDurably(KEY_AUTO_SYNC_LAST_AT_MS, safeNow.toString())
            store.putStringDurably(
                KEY_AUTO_SYNC_LAST_STATUS,
                outcome.message.ifBlank { strings.autoSyncStatusPausedHttp(outcome.statusCode) },
            )
            store.remove(KEY_AUTO_SYNC_NEXT_RETRY_AT_MS)
        }
        is SyncOutcome.Skipped -> {
            if (outcome.reason.isNotBlank()) {
                store.putStringDurably(KEY_AUTO_SYNC_LAST_STATUS, outcome.reason)
            }
        }
        is SyncOutcome.Failed -> recordFailure(store, safeNow, outcome)
    }
}

private fun recordSuccess(store: KeyValueStore, safeNow: Long, rev: Long, status: String) {
    store.putStringDurably(KEY_AUTO_SYNC_LAST_AT_MS, safeNow.toString())
    store.putStringDurably(KEY_AUTO_SYNC_LAST_REV, rev.coerceAtLeast(0L).toString())
    store.putStringDurably(KEY_AUTO_SYNC_LAST_STATUS, status)
    store.remove(KEY_AUTO_SYNC_PENDING_CONFIRM)
    clearAutoSyncPauseIn(store)
}

private fun recordFailure(store: KeyValueStore, safeNow: Long, outcome: SyncOutcome.Failed) {
    val nextFailures = (store.getString(KEY_AUTO_SYNC_CONSECUTIVE_FAILURES)?.toIntOrNull() ?: 0)
        .coerceAtLeast(0) + 1
    val delay = maxOf(autoSyncBackoffMs(nextFailures), outcome.retryAfterMs.coerceAtLeast(0L))
        .coerceAtMost(MAX_AUTO_SYNC_BACKOFF_MS)
    store.putStringDurably(KEY_AUTO_SYNC_LAST_AT_MS, safeNow.toString())
    store.putStringDurably(KEY_AUTO_SYNC_LAST_STATUS, outcome.message.ifBlank { SettingsStrings.current.autoSyncStatusFailed })
    store.putStringDurably(KEY_AUTO_SYNC_CONSECUTIVE_FAILURES, nextFailures.toString())
    store.putStringDurably(KEY_AUTO_SYNC_NEXT_RETRY_AT_MS, (safeNow + delay).toString())
}

private fun KeyValueStore.readBool(key: String, default: Boolean): Boolean =
    getString(key)?.toBooleanStrictOrNull() ?: default
