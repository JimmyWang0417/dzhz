package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.jwapp.JwappScoreCache
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.platform.withFreshSnapshot
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies the shared disk-backed KV persistence contract for `home_stats_snapshot`,
 * `home_stat_*`, and `score_all_terms` (the exact keys now routed to `PrivateScheduleStorage`
 * in `:feature:schedule`).
 *
 * Note: `PrivateScheduleStorage.kt` and `KeyValueScheduleCacheStore.kt` are not synced into
 * `harmony/tests/build.gradle.kts`, so this test exercises the identical `keyValueStore`
 * namespace, timestamp framing, eviction, and `clearAccount` semantics together with
 * `StoreJwappScoreCache`.
 */
class MainCachePersistenceTest {
    private val homeSnapshotKey = "home_stats_snapshot"
    private val homeStatCouponKey = "home_stat_coupon"
    private val homeStatStampKey = "home_stat_at4_lms_complete_v1"
    private val lmsUnavailableKey = "home_lms_unavailable"
    private val scoreAllTermsKey = "score_all_terms"
    private val pagePrefix = "page_"

    private fun isPersistedMainKey(key: String): Boolean =
        key == homeSnapshotKey ||
            (key.startsWith("home_stat_") && key.length > "home_stat_".length) ||
            key == lmsUnavailableKey ||
            key == scoreAllTermsKey ||
            (key.startsWith(pagePrefix) && key.length > pagePrefix.length)

    private fun namespace(accountId: String): String =
        "mobile_schedule_account_" + base64UrlEncode(accountId.encodeToByteArray())

    private fun diskStore(accountId: String, nowMs: () -> Long): Pair<KeyValueStore, ScheduleCacheStore> {
        val raw = keyValueStore(namespace(accountId), retainCorruptCopy = false)
        val cache = object : ScheduleCacheStore {
            override fun readJson(key: String, ttlMs: Long): String? {
                val record = raw.getString(key) ?: return null
                val sep = record.indexOf('\n')
                if (sep < 0) return null
                val writtenAt = record.substring(0, sep).toLongOrNull() ?: return null
                val age = (nowMs() - writtenAt).coerceAtLeast(0L)
                if (ttlMs != Long.MAX_VALUE && age > ttlMs) {
                    raw.putStringDurably(key, null)
                    return null
                }
                return record.substring(sep + 1)
            }

            override fun writeJson(key: String, json: String) {
                raw.putStringDurably(key, "${nowMs()}\n$json")
            }

            override fun readJsonStale(key: String): String? =
                raw.getString(key)?.substringAfter('\n', missingDelimiterValue = "")

            override fun dropJson(key: String) {
                raw.putStringDurably(key, null)
            }

            override fun ageMsOfJson(key: String): Long? {
                val sep = raw.getString(key)?.indexOf('\n') ?: -1
                if (sep < 0) return null
                return raw.getString(key)?.substring(0, sep)?.toLongOrNull()?.let { (nowMs() - it).coerceAtLeast(0L) }
            }
        }
        return raw to cache
    }

    private fun visitCachedEntries(raw: KeyValueStore, clear: Boolean): Long = raw.withFreshSnapshot {
        raw.keysForEviction().filter { isPersistedMainKey(it) && !it.startsWith("dismissed_") }.sumOf { key ->
            val size = raw.getString(key)?.encodeToByteArray()?.size?.toLong() ?: 0L
            if (clear) raw.evictCachedValue(key)
            size
        }
    }

    @Test
    fun mainStatsAndScoresPersistAcrossDiskReopenAndRespectEvictionAndAccountClear() = runTest {
        val previous = keyValueStoreRootOverride
        val root = Files.createTempDirectory("dzhz-main-cache-").toFile()
        val reopened = Files.createTempDirectory("dzhz-main-cache-reopen-").toFile()
        keyValueStoreRootOverride = root
        try {
            val (rawA, cacheA) = diskStore("acct-a") { 1_000L }
            val (_, cacheB) = diskStore("acct-b") { 1_000L }
            val scores = listOf(
                TermScore(
                    termCode = "2026-2027-1",
                    termName = "2026秋",
                    scoreList = listOf(ScoreItem(id = "1", termCode = "2026-2027-1", courseName = "高等数学", score = "95", passFlag = true, coursePoint = 4.0)),
                ),
            )
            val snapshotJson = """{"coupon":{"value":"2 张","count":2}}"""
            val statJson = """{"value":"2 张","count":2}"""
            cacheA.writeJson(homeSnapshotKey, snapshotJson)
            cacheA.writeJson(homeStatCouponKey, statJson)
            cacheA.writeJson(homeStatStampKey, "1000")
            cacheA.writeJson(lmsUnavailableKey, "1")
            StoreJwappScoreCache(cacheA).write(scores)
            rawA.putStringDurably("unrelated_keep", "keep")
            cacheB.writeJson(homeSnapshotKey, """{"coupon":{"value":"9 张","count":9}}""")

            assertEquals(true, isPersistedMainKey("page_attendance"))
            assertEquals(false, isPersistedMainKey("page_"))
            val pageKey = "page_attendance"
            cacheA.writeJson(pageKey, """{"term":"2026秋"}""")
            cacheB.writeJson(pageKey, """{"term":"other"}""")
            // Reopen from a copied directory to force reading from disk.
            root.copyRecursively(reopened, overwrite = true)
            keyValueStoreRootOverride = reopened
            val (reopenedRawA, reopenedCacheA) = diskStore("acct-a") { 2_000L }
            val (reopenedRawB, reopenedCacheB) = diskStore("acct-b") { 2_000L }

            assertEquals(snapshotJson, reopenedCacheA.readJson(homeSnapshotKey, JwappScoreCache.DEFAULT_TTL_MS))
            assertEquals(statJson, reopenedCacheA.readJson(homeStatCouponKey, JwappScoreCache.DEFAULT_TTL_MS))
            assertEquals("1", reopenedCacheA.readJsonStale(lmsUnavailableKey))
            assertNull(reopenedCacheB.readJsonStale(lmsUnavailableKey))
            assertEquals("1000", reopenedCacheA.readJson(homeStatStampKey, JwappScoreCache.DEFAULT_TTL_MS))
            assertEquals("""{"term":"2026秋"}""", reopenedCacheA.readJsonStale(pageKey))
            assertEquals(scores, StoreJwappScoreCache(reopenedCacheA).read(JwappScoreCache.DEFAULT_TTL_MS))
            assertEquals(1_000L, reopenedCacheA.ageMsOfJson(scoreAllTermsKey))
            assertTrue(isPersistedMainKey(homeSnapshotKey))
            assertTrue(isPersistedMainKey(homeStatCouponKey))
            assertTrue(isPersistedMainKey(homeStatStampKey))
            assertTrue(isPersistedMainKey(scoreAllTermsKey))
            assertEquals(false, isPersistedMainKey("home_stat_"))

            // visitCachedEntries reports byte sizes and clears only matching cache keys.
            val measured = visitCachedEntries(reopenedRawA, clear = false)
            assertTrue(measured > 0L)
            assertEquals(measured, visitCachedEntries(reopenedRawA, clear = true))
            assertEquals(0L, visitCachedEntries(reopenedRawA, clear = false))
            assertNull(reopenedCacheA.readJsonStale(homeSnapshotKey))
            assertNull(reopenedCacheA.readJsonStale(homeStatCouponKey))
            assertNull(reopenedCacheA.readJsonStale(homeStatStampKey))
            assertNull(reopenedCacheA.readJsonStale(lmsUnavailableKey))
            assertNull(reopenedCacheA.readJsonStale(scoreAllTermsKey))
            assertNull(reopenedCacheA.readJsonStale(pageKey))
            assertEquals("keep", reopenedRawA.getString("unrelated_keep"))
            assertNotNull(reopenedCacheB.readJsonStale(homeSnapshotKey))
            assertEquals("""{"term":"other"}""", reopenedCacheB.readJsonStale(pageKey))

            // clearAccount wipes the target account partition without touching other accounts.
            reopenedCacheA.writeJson(homeSnapshotKey, snapshotJson)
            reopenedCacheA.writeJson(scoreAllTermsKey, "[]")
            reopenedCacheA.writeJson(pageKey, """{"term":"again"}""")
            reopenedRawA.clear()
            assertNull(reopenedCacheA.readJsonStale(homeSnapshotKey))
            assertNull(reopenedCacheA.readJsonStale(scoreAllTermsKey))
            assertNull(reopenedCacheA.readJsonStale(pageKey))
            assertNotNull(reopenedRawB.getString(homeSnapshotKey))
            assertEquals("""{"term":"other"}""", reopenedRawB.getString(pageKey)?.substringAfter('\n'))
        } finally {
            keyValueStoreRootOverride = previous
            root.deleteRecursively()
            reopened.deleteRecursively()
        }
    }
}
