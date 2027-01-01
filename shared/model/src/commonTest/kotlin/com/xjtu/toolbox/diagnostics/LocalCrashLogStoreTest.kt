package com.xjtu.toolbox.diagnostics

import com.xjtu.toolbox.platform.KeyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LocalCrashLogStoreTest {
    private class MemoryStore(var failDurableWrite: Boolean = false) : KeyValueStore {
        private val strings = mutableMapOf<String, String>()
        private val bools = mutableMapOf<String, Boolean>()
        private val ints = mutableMapOf<String, Int>()
        private val sets = mutableMapOf<String, Set<String>>()

        override fun getString(key: String): String? = strings[key]
        override fun putString(key: String, value: String?) {
            if (value == null) strings.remove(key) else strings[key] = value
        }
        override fun putStringDurably(key: String, value: String?) {
            if (failDurableWrite) error("disk full")
            putString(key, value)
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = bools[key] ?: default
        override fun putBoolean(key: String, value: Boolean) { bools[key] = value }
        override fun getInt(key: String, default: Int): Int = ints[key] ?: default
        override fun putInt(key: String, value: Int) { ints[key] = value }
        override fun getStringSet(key: String): Set<String>? = sets[key]
        override fun putStringSet(key: String, value: Set<String>) { sets[key] = value.toSet() }
        override fun remove(key: String) {
            strings.remove(key)
            bools.remove(key)
            ints.remove(key)
            sets.remove(key)
        }
        override fun contains(key: String): Boolean = key in strings || key in bools || key in ints || key in sets
        override fun keys(): Set<String> = strings.keys + bools.keys + ints.keys + sets.keys
        override fun clear() {
            strings.clear()
            bools.clear()
            ints.clear()
            sets.clear()
        }
    }

    @Test
    fun defaultsOffAndDoesNotRecordWhenDisabled() {
        val prefsStore = MemoryStore()
        val logStore = MemoryStore()
        val prefs = DiagnosticsPreferences(prefsStore)
        val logs = LocalCrashLogStore(logStore, prefs)

        assertFalse(prefs.localCrashLogEnabled)
        assertNull(logs.record("IllegalStateException: boom", recordedAtMs = 1_700_000_000_000L))
        assertTrue(logs.entries().isEmpty())
        assertEquals(0, logs.totalBytes())
        assertEquals("", logs.formatForViewing())
    }

    @Test
    fun redactsCredentialsTokensPiiAndQueryStringsBeforeStoring() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        val logs = LocalCrashLogStore(MemoryStore(), prefs)
        assertTrue(prefs.setLocalCrashLogEnabled(true))

        val secretToken = "abcdefghijklmnopqrstuvwxyz0123456789ABCDEF"
        val raw = """
            java.lang.IllegalStateException: failed request
            url=https://auth.example.edu/login?ticket=ST-999999-secret&code=oauth123&extra=abc
            {"password":"mySecretPassword","studentId":"2123456789","realName":"Alice","code":200}
            phone=13800138000 token=$secretToken
            at com.xjtu.toolbox.Main.run(Main.kt:42)
        """.trimIndent()

        val recorded = assertNotNull(logs.record(raw, recordedAtMs = 1_700_000_000_000L))
        val text = recorded.content

        assertFalse(text.contains("ST-999999-secret"))
        assertFalse(text.contains("oauth123"))
        assertFalse(text.contains("mySecretPassword"))
        assertFalse(text.contains("2123456789"))
        assertFalse(text.contains("Alice"))
        assertFalse(text.contains("13800138000"))
        assertFalse(text.contains(secretToken))
        assertFalse(text.contains("extra=abc"))
        assertTrue(text.contains("?…"))
        assertTrue(text.contains("<redacted>"))
        assertTrue(text.contains("\"code\":200"))
        assertTrue(text.contains("at com.xjtu.toolbox.Main.run(Main.kt:42)"))
        assertEquals(listOf(recorded), logs.entries())
    }

    @Test
    fun redactsBeforeTruncatingSoBoundaryTokensDoNotLeak() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        val logs = LocalCrashLogStore(MemoryStore(), prefs, maxEntryChars = 40, maxTotalBytes = 128)
        assertTrue(prefs.setLocalCrashLogEnabled(true))

        val longSecret = "SECRET_TOKEN_0123456789_ABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val raw = "Error prefix 1234567890 value=$longSecret"
        val entry = assertNotNull(logs.record(raw, recordedAtMs = 1_700_000_000_000L))

        assertTrue(entry.content.length <= 40)
        assertFalse(entry.content.contains("SECRET_TOKEN"))
    }

    @Test
    fun enforcesMaxEntriesAndMaxTotalBytesAndOrdersNewestFirst() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        val logs = LocalCrashLogStore(MemoryStore(), prefs, maxEntries = 3, maxEntryChars = 100, maxTotalBytes = 50)
        assertTrue(prefs.setLocalCrashLogEnabled(true))

        logs.record("entry-one-11111", recordedAtMs = 1_000L)
        logs.record("entry-two-22222", recordedAtMs = 2_000L)
        logs.record("entry-three-333", recordedAtMs = 3_000L)
        logs.record("entry-four-4444", recordedAtMs = 4_000L)

        val entries = logs.entries()
        assertTrue(entries.size <= 3)
        assertTrue(logs.totalBytes() <= 50)
        assertEquals("entry-four-4444", entries.first().content)
        assertTrue(entries.none { it.content == "entry-one-11111" })

        val formatted = logs.formatForViewing()
        assertTrue(formatted.contains("entry-four-4444"))
        assertTrue(formatted.contains("1970-01-01"))
    }

    @Test
    fun clearAndDisableRemoveStoredLogs() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        val logs = LocalCrashLogStore(MemoryStore(), prefs)
        assertTrue(prefs.setLocalCrashLogEnabled(true))

        assertNotNull(logs.record("boom-1", recordedAtMs = 1_000L))
        assertNotNull(logs.record("boom-2", recordedAtMs = 2_000L))
        assertEquals(2, logs.entries().size)

        assertTrue(logs.clear())
        assertTrue(logs.entries().isEmpty())
        assertEquals(0, logs.totalBytes())

        assertNotNull(logs.record("boom-3", recordedAtMs = 3_000L))
        assertEquals(1, logs.entries().size)
        assertTrue(prefs.setLocalCrashLogEnabled(false, logs))
        assertFalse(prefs.localCrashLogEnabled)
        assertTrue(logs.entries().isEmpty())
    }

    @Test
    fun recoversGracefullyFromCorruptPayloadAndDurableWriteFailure() {
        val prefsStore = MemoryStore()
        val logStore = MemoryStore()
        val prefs = DiagnosticsPreferences(prefsStore)
        val logs = LocalCrashLogStore(logStore, prefs)

        logStore.putString("entries", "corrupt:not-a-length:payload")
        assertTrue(logs.entries().isEmpty())

        prefsStore.failDurableWrite = true
        assertFalse(prefs.setLocalCrashLogEnabled(true))
        assertFalse(prefs.localCrashLogEnabled)

        prefsStore.failDurableWrite = false
        assertTrue(prefs.setLocalCrashLogEnabled(true))
        logStore.failDurableWrite = true
        assertNull(logs.record("should fail", recordedAtMs = 1_000L))
    }

    @Test
    fun rejectsOverflowingLengthsAndPreservesTheValidPrefix() {
        val store = MemoryStore()
        store.putString("entries", "5:2:ok9:2147483647:x")
        val logs = LocalCrashLogStore(store, DiagnosticsPreferences(MemoryStore()))
        assertEquals(listOf(CrashLogEntry(5, "ok")), logs.entries())
    }

    @Test
    fun trimsOnCharacterBoundariesAndKeepsNullableTypes() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        assertTrue(prefs.setLocalCrashLogEnabled(true))
        val raw = "a🎓b"
        fun clipped(chars: Int, bytes: Int) =
            LocalCrashLogStore(MemoryStore(), prefs, maxEntryChars = chars, maxTotalBytes = bytes).record(raw)?.content
        assertEquals("a", clipped(2, 20))
        assertEquals("a", clipped(4, 4))
        assertEquals("a🎓", clipped(4, 5))
        assertEquals("foo?.bar() List<String?>", redactCrashText("foo?.bar() List<String?>"))
        assertEquals("String? ?: https://site/a?…", redactCrashText("String? ?: https://site/a?x=1"))
    }

    @Test
    fun handlesColonsAndNewlinesLosslessly() {
        val prefs = DiagnosticsPreferences(MemoryStore())
        val logs = LocalCrashLogStore(MemoryStore(), prefs)
        assertTrue(prefs.setLocalCrashLogEnabled(true))

        val raw = "123:456:msg\nline2:detail\nline3"
        val entry = assertNotNull(logs.record(raw, recordedAtMs = 5_000L))
        assertEquals(entry, logs.entries().single())
    }
}
