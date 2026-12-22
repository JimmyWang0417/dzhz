package com.xjtu.toolbox.agent

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PidaiPokeStateTest {
    @Test fun eachOwnerStartsQuietAndOnlyExplicitTapsAdvanceReplies() {
        val prefs = AgentMemoryTest.FakeStore()
        val first = PidaiPokeState { prefs }
        val second = PidaiPokeState { prefs }
        assertNull(first.heroLine)
        first.poke()
        assertEquals("悄悄告诉你：连戳我三下有彩蛋", first.heroLine)
        assertEquals(1, first.heroPokes)
        repeat(15) { index ->
            first.poke()
            assertEquals(index + 2, first.heroPokes)
            assertFalse(first.heroLine.isNullOrBlank())
        }
        assertNull(second.heroLine)
        assertEquals(0, second.heroPokes)
        second.poke()
        assertEquals(1, second.heroPokes)
        assertTrue(second.heroLine != "悄悄告诉你：连戳我三下有彩蛋")
        assertEquals(mapOf<String, Any>("combo_hint_shown" to true), prefs.map)
    }

    @Test fun offKeepsHintUnusedAndLowAllowsTapsWithoutLoadingFactsForFirstReply() {
        val prefs = AgentMemoryTest.FakeStore()
        val state = PidaiPokeState { prefs }
        prefs.putString("level", "OFF")
        state.poke()
        assertNull(state.heroLine)
        assertEquals(0, state.heroPokes)
        assertFalse(prefs.contains("combo_hint_shown"))
        prefs.putString("level", "LOW")
        val hint = pickPidaiPoke(prefs, { error("first tap read recent lines") }, { error("first tap loaded facts") })
        assertEquals("悄悄告诉你：连戳我三下有彩蛋", hint?.text)
        assertNull(hint?.line)
        var loaded = false
        val next = pickPidaiPoke(prefs, { emptyList() }) { loaded = true; ChatterFacts() }
        assertTrue(loaded)
        assertFalse(next?.line == null)
        assertEquals(next?.line?.text, next?.text)
        prefs.putString("level", "OFF")
        assertNull(pickPidaiPoke(prefs, { error("disabled") }, { error("disabled") }))
    }

    @Test fun scrollingNeedsVerticalTravelAndIgnoresDraggingTheOrb() {
        try {
            PidaiTouch.record(Offset.Zero, true, 24f)
            PidaiTouch.record(Offset(80f, 24f), true, 24f)
            assertFalse(PidaiTouch.scrolling)
            PidaiTouch.record(Offset(80f, 25f), true, 24f)
            assertTrue(PidaiTouch.scrolling)
            assertEquals(Offset(80f, 25f), PidaiTouch.point())
            PidaiTouch.record(Offset.Zero, false, 24f)
            assertFalse(PidaiTouch.scrolling)
            PidaiTouch.orbHeld = true
            PidaiTouch.record(Offset.Zero, true, 24f)
            PidaiTouch.record(Offset(0f, 48f), true, 24f)
            assertFalse(PidaiTouch.scrolling)
        } finally {
            PidaiTouch.orbHeld = false
            PidaiTouch.record(Offset.Zero, false, 24f)
        }
    }
}
