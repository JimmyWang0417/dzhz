package com.xjtu.toolbox.data

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SiteUsageStoreTest {
    @Test
    fun legacyOrderIsReadBeforeMigrationAndRemovedOnFirstRecord() {
        val prefs = UsagePrefs("recent_site_keys" to "jwxt,,library, ,ss")
        val usage = SiteUsageStore(prefs) { 100L }

        assertEquals(listOf("jwxt", "library", "ss"), usage.topSites(3))
        usage.recordSiteUse(" ")
        assertEquals(mapOf("recent_site_keys" to "jwxt,,library, ,ss"), prefs.values)

        usage.recordSiteUse(LoginType.LIBRARY)
        assertEquals(mapOf("site_usage" to "jwxt:3.000:100,library:3.000:100,ss:1.000:100"), prefs.values)
    }

    @Test
    fun existingScoresTakePrecedenceAndTypedKeysMatchThePersistedFormat() {
        val now = 100L + SiteUsage.HALF_LIFE_MS
        val prefs = UsagePrefs("site_usage" to "ss:2.500:100,broken", "recent_site_keys" to "jwxt")
        val usage = SiteUsageStore(prefs) { now }

        usage.recordSiteUse(LoginType.SS)
        usage.recordSiteUse(LoginType.QMS)

        assertEquals(listOf("ss", "qms"), usage.topSites(3))
        assertEquals(mapOf("site_usage" to "ss:2.250:$now,qms:1.000:$now"), prefs.values)
    }

    @Test
    fun failedWriteKeepsLegacyDataAvailableForRetry() {
        val prefs = UsagePrefs("recent_site_keys" to "ss")
        val usage = SiteUsageStore(prefs) { 200L }

        prefs.failWrites = true
        assertFailsWith<IllegalStateException> { usage.recordSiteUse(LoginType.SS) }
        assertEquals(mapOf("recent_site_keys" to "ss"), prefs.values)

        prefs.failWrites = false
        usage.recordSiteUse(LoginType.SS)
        assertEquals(mapOf("site_usage" to "ss:2.000:200"), prefs.values)
    }

    @Test
    fun recordKeepsAtMostTwelveSitesAndStableTies() {
        val initial = (1..12).associate { "site$it" to SiteUsage.Entry(1.0, 100L) }

        val recorded = SiteUsage.record(initial, "site13", 100L)

        assertEquals(initial.keys.toList(), SiteUsage.top(recorded, 12, 100L))
        assertEquals(12, recorded.size)
    }

    @Test
    fun codecKeepsApkPrecisionAndSkipsMalformedEntries() {
        val entries = SiteUsage.decode("a:1.2345:2,b:5e-4:3,c:-0.0:4,d:9.9995:5,broken,:1:2")

        assertEquals("a:1.235:2,b:0.001:3,c:-0.000:4,d:10.000:5", SiteUsage.encode(entries))
    }

    private class UsagePrefs(vararg initial: Pair<String, String>) : KeyValueStore {
        val values = mutableMapOf(*initial)
        var failWrites = false

        override fun getString(key: String) = values[key]
        override fun putString(key: String, value: String?) {
            check(!failWrites)
            if (value == null) values.remove(key) else values[key] = value
        }

        override fun remove(key: String) { values.remove(key) }
        override fun contains(key: String) = key in values
        override fun clear() = values.clear()

        override fun getBoolean(key: String, default: Boolean): Boolean = error("Unexpected preference read")
        override fun putBoolean(key: String, value: Boolean): Unit = error("Unexpected preference write")
        override fun getInt(key: String, default: Int): Int = error("Unexpected preference read")
        override fun putInt(key: String, value: Int): Unit = error("Unexpected preference write")
        override fun getStringSet(key: String): Set<String>? = error("Unexpected preference read")
        override fun putStringSet(key: String, value: Set<String>): Unit = error("Unexpected preference write")
    }
}
