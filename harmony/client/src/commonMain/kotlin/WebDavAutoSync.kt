package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.platform.DeferredTask
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.WRITTEN_AT_SUFFIX
import com.xjtu.toolbox.platform.WEBDAV_CREDENTIALS_STORE
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.coroutines.CancellationException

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

/** The UI may hold the merge and mirror plans of the same download simultaneously.
 * Callers serialize access and keep expensive decoding outside the lock. */
internal class SyncRestorePreviews<P : Any, T : Any> {
    private var source: ByteArray? = null
    private var epoch = 0L
    private var token = Any()
    private val plans = mutableMapOf<String, Pair<P, T>>()

    fun begin(bytes: ByteArray, currentEpoch: Long): Any {
        if (source !== bytes) {
            clear()
            source = bytes
            epoch = currentEpoch
        }
        requireCurrent(token, currentEpoch)
        return token
    }

    fun remember(mode: String, started: Any, currentEpoch: Long, plan: P, target: T) {
        requireCurrent(started, currentEpoch)
        plans[mode] = plan to target
    }

    fun take(plan: P, currentEpoch: Long): T {
        requireCurrent(token, currentEpoch)
        val target = plans.values.firstOrNull { it.first === plan }?.second
            ?: throw CancellationException("Import preview expired")
        clear()
        return target
    }

    private fun requireCurrent(started: Any, currentEpoch: Long) {
        if (source == null || token !== started || epoch != currentEpoch) {
            throw CancellationException("Import preview expired")
        }
    }

    fun clear() {
        token = Any()
        source = null
        plans.clear()
    }
}

/** FileStore hides sidecars from keys(). Read them explicitly in the same process snapshot. */
internal fun <V> KeyValueStore.syncSnapshot(decode: (String, String) -> V): Map<String, V> =
    withFreshSnapshot {
        buildMap {
            for (key in this@syncSnapshot.keys()) {
                if (key.endsWith(WRITTEN_AT_SUFFIX)) continue
                val raw = this@syncSnapshot.getString(key) ?: continue
                put(key, decode(key, raw))
                val sidecar = key + WRITTEN_AT_SUFFIX
                this@syncSnapshot.getString(sidecar)?.toLongOrNull()?.takeIf { it >= 0 }?.let {
                    put(sidecar, decode(sidecar, it.toString()))
                }
            }
        }
    }

/** Only infer a numeric type when writing it back reproduces the exact stored text. */
internal fun syncScalar(raw: String): Any =
    raw.toBooleanStrictOrNull()
        ?: raw.toIntOrNull()?.takeIf { it.toString() == raw }
        ?: raw.toLongOrNull()?.takeIf { it.toString() == raw }
        ?: raw.toFloatOrNull()?.takeIf { it.isFinite() && it.toString() == raw }
        ?: raw

internal inline fun <T> attemptUnlessCancelled(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (failure: Exception) {
    Result.failure(failure)
}
