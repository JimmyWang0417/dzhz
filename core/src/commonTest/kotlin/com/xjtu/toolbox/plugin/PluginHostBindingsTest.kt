package com.xjtu.toolbox.plugin

import kotlin.test.*

class PluginHostBindingsTest {
    private val files = mutableMapOf<String, ByteArray>()
    private val focused = mutableMapOf<String, Long?>()
    private val pending = mutableMapOf<Int, PluginHostReminder?>()
    private val bindings = PluginHostBindings(
        read = { key, limit -> files[key]?.also { check(it.size <= limit) } },
        replace = { key, data -> files[key] = data.copyOf() },
        remove = { files.remove(it) },
        focus = { key, value -> focused[key] = value },
        reminder = { id, next, _, dismiss -> if (dismiss) pending.remove(id) else pending[id] = next },
    )

    @Test fun stateFocusAndRemindersRemainBoundToOnePluginAcrossRecreation() {
        val a = bindings.bind("test.first", 0x500001)
        val b = bindings.bind("test.second", 0x500002)
        a.writeState(byteArrayOf(1))
        b.writeState(byteArrayOf(2))
        a.setFocusUntilMs(1000L)
        b.setFocusUntilMs(2000L)
        a.syncReminder(PluginHostReminder(1000L, "one", ""))
        val later = PluginHostReminder(2000L, "two", "")
        b.syncReminder(later)
        bindings.revoke(a)
        assertFailsWith<IllegalStateException> { a.writeState(byteArrayOf(3)) }
        val restored = bindings.bind("test.first", 0x500001)
        assertContentEquals(byteArrayOf(1), restored.readState())
        bindings.revoke(a, uninstall = true)
        assertFailsWith<IllegalStateException> { a.syncReminder(later) }
        assertFailsWith<IllegalStateException> { a.setFocusUntilMs(3000L) }
        assertContentEquals(byteArrayOf(1), restored.readState())
        bindings.revoke(restored, uninstall = true)
        assertNull(bindings.bind("test.first", 0x500001).readState())
        assertNull(focused["test.first"])
        assertContentEquals(byteArrayOf(2), b.readState())
        assertEquals(2000L, focused["test.second"])
        assertEquals(setOf(b.noticeId), pending.keys)
        assertEquals(later, pending[b.noticeId])
    }

    @Test fun legacyStateRemainsReadableAndOversizeWriteCannotOverwriteIt() {
        val bytes = ByteArray(4096) { 42 }
        files["bundled-test.first.json"] = bytes
        val service = bindings.bind("test.first", 0x500001)
        assertContentEquals(bytes, service.readState())
        assertFailsWith<IllegalArgumentException> { service.writeState(ByteArray(4097)) }
        assertContentEquals(bytes, service.readState())
    }

    @Test fun retiredPackageWithoutLiveSessionKeepsStateUntilUninstall() {
        files["bundled-test.old.json"] = byteArrayOf(3)
        focused["test.old"] = 1000L
        bindings.bind("test.other", 0x500002)
        bindings.retire("test.old")
        assertNull(focused["test.old"])
        assertTrue("bundled-test.old.json" in files)
        bindings.retire("test.old", uninstall = true)
        assertTrue(files.isEmpty())
        assertEquals(setOf(0x500002), bindings.activeSlots)
        assertFailsWith<IllegalArgumentException> { bindings.retire("../other", uninstall = true) }
    }

    @Test fun disablingRetiresSessionAndRemindersButKeepsInstalledState() {
        val session = bindings.bind("test.disabled", 0x500005)
        session.writeState(byteArrayOf(7))
        session.setFocusUntilMs(3000L)
        session.syncReminder(PluginHostReminder(3000L, "later", ""))

        // OhosPluginHost uses retire(id, uninstall = false) after persisting disabled state.
        bindings.retire("test.disabled", uninstall = false)

        assertTrue(bindings.activeIds.isEmpty())
        assertTrue(bindings.activeSlots.isEmpty())
        assertNull(focused["test.disabled"])
        assertTrue(pending.isEmpty())
        assertContentEquals(byteArrayOf(7), files["bundled-test.disabled.json"])
        assertFailsWith<IllegalStateException> { session.readState() }
        assertContentEquals(byteArrayOf(7), bindings.bind("test.disabled", 0x500005).readState())
    }

    @Test fun uninstallRemovesPrivateStateEvenWhenPlatformCleanupFails() {
        val removed = mutableListOf<String>()
        val reminderCalls = mutableListOf<Int>()
        val bindings = PluginHostBindings(
            read = { key, _ -> files[key] },
            replace = { key, data -> files[key] = data.copyOf() },
            remove = { removed += it; files.remove(it) },
            focus = { _, _ -> error("focus store unavailable") },
            reminder = { id, _, _, _ -> reminderCalls += id; error("system reminder unavailable") },
        )
        val session = bindings.bind("test.failure", 0x500003)
        session.writeState(byteArrayOf(9))

        assertFailsWith<IllegalStateException> { bindings.retire("test.failure", uninstall = true) }

        assertEquals(listOf(0x500003), reminderCalls)
        assertEquals(listOf("bundled-test.failure.json"), removed)
        assertTrue("bundled-test.failure.json" !in files)
        assertTrue(bindings.activeIds.isEmpty())
        assertFailsWith<IllegalStateException> { session.writeState(byteArrayOf(10)) }
    }

    @Test fun failedReminderRevocationDoesNotKeepTheSessionUsable() {
        val bindings = PluginHostBindings(
            read = { _, _ -> null },
            replace = { _, _ -> },
            remove = {},
            focus = { _, _ -> },
            reminder = { _, _, _, _ -> error("system reminder unavailable") },
        )
        val session = bindings.bind("test.cancel", 0x500004)

        assertFailsWith<IllegalStateException> { bindings.revoke(session) }

        assertTrue(bindings.activeIds.isEmpty())
        assertFailsWith<IllegalStateException> { session.syncReminder(null, dismiss = true) }
    }

    @Test fun invalidNamespaceOrNonPluginNotificationSlotCannotBind() {
        assertFailsWith<IllegalArgumentException> { bindings.bind("../registry", 0x500001) }
        assertFailsWith<IllegalArgumentException> { bindings.bind("test.first", 1) }
        assertFailsWith<IllegalArgumentException> { bindings.bind("test.first", 0x600000) }
        bindings.bind("test.first", 0x500001)
        assertFailsWith<IllegalArgumentException> { bindings.bind("test.second", 0x500001) }
        assertFailsWith<IllegalArgumentException> { bindings.bind("test.first", 0x500002) }
    }
}
