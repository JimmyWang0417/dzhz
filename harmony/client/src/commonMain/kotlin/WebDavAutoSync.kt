package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.platform.WEBDAV_CREDENTIALS_STORE

/** HarmonyOS WebDAV auto-sync WorkScheduler contract (pure KMP for JVM tests). */
internal object WebDavAutoSyncWork {
    /** Distinct from notice (1..2), community (3), campus (4..7), library (10..13), and Pidai (20). */
    const val WORK_ID = 21
    const val WORK_NAME = "webdav_auto_sync"

    /** HarmonyOS WorkScheduler enforces a 2-hour floor on repeatCycleTime. */
    const val MIN_INTERVAL_MS = 2 * 60 * 60 * 1000L

    const val SYNC_STORE = "webdav_sync"
    const val CREDENTIALS_STORE = WEBDAV_CREDENTIALS_STORE

    fun isEligibleAccount(accountId: String?): Boolean =
        !accountId.isNullOrBlank() && accountId != DEMO_ACCOUNT_ID

    fun shouldRun(
        activeAccountId: String?,
        configured: Boolean,
        enabled: Boolean,
        pausedAuth: Boolean,
        hasCredentials: Boolean,
    ): Boolean = isEligibleAccount(activeAccountId) && configured && enabled && !pausedAuth && hasCredentials

    fun intervalMs(intervalMinutes: Int): Long = when {
        intervalMinutes <= 0 -> 0L
        else -> (intervalMinutes.toLong() * 60_000L).coerceAtLeast(MIN_INTERVAL_MS)
    }

    fun deferredTask(
        activeAccountId: String?,
        configured: Boolean,
        enabled: Boolean,
        pausedAuth: Boolean,
        intervalMinutes: Int,
        hasCredentials: Boolean = true,
    ): DeferredTask {
        val active = shouldRun(
            activeAccountId = activeAccountId,
            configured = configured,
            enabled = enabled,
            pausedAuth = pausedAuth,
            hasCredentials = hasCredentials,
        ) && intervalMinutes > 0
        return DeferredTask(
            id = WORK_ID,
            name = WORK_NAME,
            intervalMs = if (active) intervalMs(intervalMinutes) else 0L,
            enabled = active,
        )
    }
}
