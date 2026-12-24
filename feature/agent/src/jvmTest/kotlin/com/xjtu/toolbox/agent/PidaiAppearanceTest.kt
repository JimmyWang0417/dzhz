package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.keyValueStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PidaiAppearanceTest {
    private val prefs = keyValueStore("pidai_appearance").apply { clear() }
    private val store = PidaiAppearanceStore(prefs)

    @Test
    fun `存什么读什么，没存过是默认`() {
        assertEquals(PidaiAppearanceStore.Saved(CLASSIC_ID, com.xjtu.toolbox.agent.bot.DEFAULT_SHAPE_ID, com.xjtu.toolbox.agent.bot.DEFAULT_COLOR_ID), store.load())
        store.save("clawd", com.xjtu.toolbox.agent.bot.DEFAULT_SHAPE_ID, com.xjtu.toolbox.agent.bot.DEFAULT_COLOR_ID, plain = true, keptIn = "cat")
        val saved = store.load()
        assertEquals("clawd", saved.character)
        assertEquals("cat", saved.keptIn)
        assertEquals(true, saved.plain)
    }

    @Test
    fun `下线的角色回到经典小岱，皮肤包的残留清掉`() {
        prefs.putString("character", "ghost")
        prefs.putString("skin", "old")
        assertEquals(CLASSIC_ID, store.load().character)
        assertFalse(prefs.contains("skin"))
    }

    @Test
    fun `口吻存成空串是不要口吻，删掉才回默认`() {
        assertNull(store.persona("clawd"))
        store.savePersona("clawd", "")
        assertEquals("", store.persona("clawd"))
        store.savePersona("clawd", null)
        assertNull(store.persona("clawd"))
    }
}
