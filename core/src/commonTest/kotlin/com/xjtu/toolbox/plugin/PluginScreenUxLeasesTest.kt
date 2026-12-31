package com.xjtu.toolbox.plugin

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PluginScreenUxLeasesTest {
    @Test fun aggregatesAcrossSessionsAndPluginsWithDeterministicBrightnessAndClamping() {
        val emissions = mutableListOf<ScreenUxState>()
        val leases = PluginScreenUxLeases(onStateChanged = { emissions += it })

        // First lease clamps brightness below 0.05f.
        val s1 = leases.acquireOrUpdate("plugin.alpha", "page-1", keepScreenOn = true, brightness = 0.01f)
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.05f, sensitiveContent = false), s1)

        // Updating same session preserves unspecified fields and clamps > 1.0f.
        val s2 = leases.acquireOrUpdate("plugin.alpha", "page-1", sensitiveContent = true)
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.05f, sensitiveContent = true), s2)

        // Second plugin lease overrides brightness (most recently updated non-null wins).
        val s3 = leases.acquireOrUpdate("plugin.beta", "page-2", brightness = 1.5f)
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 1.0f, sensitiveContent = true), s3)

        // Releasing plugin.beta restores plugin.alpha's brightness.
        val s4 = leases.releaseSession("plugin.beta", "page-2")
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.05f, sensitiveContent = true), s4)

        // No-op release does not emit duplicate state change.
        val countBeforeNoOp = emissions.size
        assertEquals(s4, leases.releaseSession("plugin.beta", "missing"))
        assertEquals(countBeforeNoOp, emissions.size)

        // Releasing plugin.alpha clears everything.
        val s5 = leases.releasePlugin("plugin.alpha")
        assertEquals(ScreenUxState(), s5)
        assertNull(leases.currentState().brightness)
        assertEquals(listOf(s1, s2, s3, s4, s5), emissions)
    }

    @Test fun rejectsInvalidPluginSessionAndNaNBrightness() {
        val leases = PluginScreenUxLeases()
        assertFailsWith<IllegalArgumentException> { leases.acquireOrUpdate("../bad", "s1") }
        assertFailsWith<IllegalArgumentException> { leases.acquireOrUpdate("plugin.alpha", " ") }
        assertFailsWith<IllegalArgumentException> {
            leases.acquireOrUpdate("plugin.alpha", "s1", brightness = Float.NaN)
        }
    }

    @Test fun releasePluginRemovesAllSessionsForThatPluginOnly() {
        val leases = PluginScreenUxLeases()
        leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true, brightness = 0.4f)
        leases.acquireOrUpdate("plugin.alpha", "p2", sensitiveContent = true, brightness = 0.9f)
        leases.acquireOrUpdate("plugin.beta", "p3", keepScreenOn = false, brightness = 0.6f)

        val after = leases.releasePlugin("plugin.alpha")
        assertEquals(ScreenUxState(keepScreenOn = false, brightness = 0.6f, sensitiveContent = false), after)
    }

    @Test fun updatingOtherPropertyDoesNotClobberAnotherPluginsBrightnessLease() {
        val leases = PluginScreenUxLeases()
        leases.acquireOrUpdate("plugin.alpha", "p1", brightness = 0.25f)
        leases.acquireOrUpdate("plugin.beta", "p2", brightness = 0.85f)

        // plugin.alpha updates keepScreenOn only; plugin.beta's newer brightness lease must stay active.
        val afterKeepOn = leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.85f, sensitiveContent = false), afterKeepOn)

        // plugin.alpha updates sensitiveContent only; plugin.beta's brightness lease must still win.
        val afterSensitive = leases.acquireOrUpdate("plugin.alpha", "p1", sensitiveContent = true)
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.85f, sensitiveContent = true), afterSensitive)

        // Releasing plugin.beta falls back cleanly to plugin.alpha's brightness.
        val afterBetaRelease = leases.releaseSession("plugin.beta", "p2")
        assertEquals(ScreenUxState(keepScreenOn = true, brightness = 0.25f, sensitiveContent = true), afterBetaRelease)
    }

    @Test fun onStateChangedCallbackCanReenterLeasesSafely() {
        val observed = mutableListOf<ScreenUxState>()
        lateinit var leases: PluginScreenUxLeases
        var reentered = false
        leases = PluginScreenUxLeases(
            onStateChanged = { state ->
                observed += state
                if (!reentered && state.keepScreenOn) {
                    reentered = true
                    // Reading currentState and releasing inside callback runs cleanly outside the lock.
                    assertEquals(state, leases.currentState())
                    leases.releaseSession("plugin.alpha", "p1")
                }
            },
        )
        leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
        assertEquals(ScreenUxState(), leases.currentState())
        assertEquals(
            listOf(ScreenUxState(keepScreenOn = true), ScreenUxState()),
            observed,
        )
    }

    @Test fun onStateChangedDeliversQueuedReentrancyAcrossAllPathsInOrder() {
        val observed = mutableListOf<ScreenUxState>()
        lateinit var leases: PluginScreenUxLeases
        var step = 0
        leases = PluginScreenUxLeases(
            onStateChanged = { state ->
                observed += state
                when (step++) {
                    0 -> {
                        // Re-enter via acquireOrUpdate and releasePlugin before the first callback returns.
                        leases.acquireOrUpdate("plugin.beta", "p2", sensitiveContent = true)
                        leases.releasePlugin("plugin.alpha")
                        // At this point, the outer callback is still running so queued states haven't fired yet.
                        assertEquals(1, observed.size)
                    }
                    1 -> leases.releaseSession("plugin.beta", "p2")
                }
            },
        )
        leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
        assertEquals(ScreenUxState(), leases.currentState())
        assertEquals(
            listOf(
                ScreenUxState(keepScreenOn = true),
                ScreenUxState(keepScreenOn = true, sensitiveContent = true),
                ScreenUxState(sensitiveContent = true),
                ScreenUxState(),
            ),
            observed,
        )
    }

    @Test fun onStateChangedDrainsQueuedReleaseBeforePropagatingCallbackFailure() {
        val observed = mutableListOf<ScreenUxState>()
        var failFirst = true
        lateinit var leases: PluginScreenUxLeases
        leases = PluginScreenUxLeases(
            onStateChanged = { state ->
                observed += state
                if (failFirst) {
                    failFirst = false
                    leases.releasePlugin("plugin.alpha")
                    error("boom")
                }
            },
        )
        val thrown = assertFailsWith<IllegalStateException> {
            leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
        }
        assertEquals("boom", thrown.message)
        // Queued release notification must be delivered without any extra call to restart delivery.
        assertEquals(ScreenUxState(), leases.currentState())
        assertEquals(
            listOf(ScreenUxState(keepScreenOn = true), ScreenUxState()),
            observed,
        )
    }

    @Test fun onStateChangedAttachesSubsequentCallbackFailuresAsSuppressed() {
        val observed = mutableListOf<ScreenUxState>()
        var callCount = 0
        lateinit var leases: PluginScreenUxLeases
        leases = PluginScreenUxLeases(
            onStateChanged = { state ->
                observed += state
                when (++callCount) {
                    1 -> {
                        leases.releasePlugin("plugin.alpha")
                        error("first")
                    }
                    2 -> error("second")
                }
            },
        )
        val thrown = assertFailsWith<IllegalStateException> {
            leases.acquireOrUpdate("plugin.alpha", "p1", keepScreenOn = true)
        }
        assertEquals("first", thrown.message)
        assertEquals(listOf("second"), thrown.suppressedExceptions.map { it.message })
        assertEquals(listOf(ScreenUxState(keepScreenOn = true), ScreenUxState()), observed)
    }

    @Test fun hostBindingsSupportsConfigurableV3StateLimit() {
        val files = mutableMapOf<String, ByteArray>()
        val bindings = PluginHostBindings(
            read = { key, limit -> files[key]?.also { check(it.size <= limit) } },
            replace = { key, data -> files[key] = data.copyOf() },
            remove = { files.remove(it) },
            focus = { _, _ -> },
            reminder = { _, _, _, _ -> },
            stateLimit = PluginHostBindings.V3_STATE_LIMIT,
        )
        val session = bindings.bind("plugin.vthree", 0x500010)
        val payload = ByteArray(1024 * 1024) { 7 }
        session.writeState(payload)
        assertContentEquals(payload, session.readState())
        assertFailsWith<IllegalArgumentException> { session.writeState(ByteArray(1024 * 1024 + 1)) }
    }
}
