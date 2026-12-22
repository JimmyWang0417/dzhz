package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.bot.DEFAULT_COLOR_ID
import com.xjtu.toolbox.agent.bot.DEFAULT_SHAPE_ID
import com.xjtu.toolbox.agent.bot.cast.CAST
import com.xjtu.toolbox.agent.bot.cast.defaultPersona
import com.xjtu.toolbox.platform.jvmFileKeyValueStore
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import kotlin.test.*

class PidaiAppearanceTest {
    @get:Rule val folder = TemporaryFolder()

    private val prefs by lazy { jvmFileKeyValueStore(folder.root.resolve("fixture.properties")) }
    private fun state() = PidaiAppearanceState(KvPidaiAppearance { prefs }).apply { load() }

    @Test fun missingPlainAndUnknownLegacyIdsFallBackIndependently() {
        prefs.putString("character", "removed")
        prefs.putString("shape", "removed")
        prefs.putString("color", "bleu")
        val host = state()
        assertEquals(CLASSIC_ID, host.characterId)
        assertNull(host.cast)
        assertEquals(DEFAULT_SHAPE_ID, host.shapeId)
        assertEquals("bleu", host.colorId)
        assertFalse(host.plain)
        prefs.putString("color", "removed")
        host.load()
        assertEquals(DEFAULT_COLOR_ID, host.colorId)
    }

    @Test fun boundBackendReceivesPartialSelectionsAndPlainDoesNotEraseThem() {
        val host = PidaiAppearanceState(KvPidaiAppearance { error("unbound backend") })
        host.load(KvPidaiAppearance { prefs })
        val character = CAST.first()
        host.set(shape = "cercle", color = "rouge")
        host.set(character = character.id)
        host.setPlain(true)
        val restored = state()
        assertTrue(restored.plain)
        assertSame(character, restored.cast)
        restored.setPlain(false)
        restored.set(character = CLASSIC_ID)
        val classic = state()
        assertFalse(classic.plain)
        assertNull(classic.cast)
        assertEquals("cercle", classic.shapeId)
        assertEquals("rouge", classic.colorId)
    }

    @Test fun emptyPersonaOverridesOnlyOneCharacterUntilReset() {
        val host = state()
        val character = CAST.first()
        assertEquals("", host.persona())
        host.setPersona(CLASSIC_ID, "  test  ")
        host.set(character = character.id)
        assertEquals(character.defaultPersona, host.persona())
        assertTrue(host.persona().isNotEmpty())
        host.setPersona(character.id, "  ")
        val restored = state()
        assertEquals("", restored.persona())
        assertEquals("test", restored.persona(CLASSIC_ID))
        restored.resetPersona(character.id)
        assertFalse(prefs.contains("persona_${character.id}"))
        assertEquals(character.defaultPersona, state().persona())
    }
}
