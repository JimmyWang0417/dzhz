package com.xjtu.toolbox.ui.glass.coui

import kotlin.test.*

class MobileGlassSourcesTest {
    @Test fun overlappingPagesAreSampledInOrderAndReleasedOnce() {
        val events = mutableListOf<String>()
        val sources = MobileGlassSources("shell", { events += "+$it" }, { events += "-$it" })
        sources.add("shell")
        assertTrue(sources.needsShell)
        sources.add("one")
        sources.add("one")
        sources.add("two")
        assertFalse(sources.needsShell)
        assertEquals(listOf("one", "two"), sources.bodies)
        sources.remove("one")
        sources.remove("one")
        assertEquals(listOf("two"), sources.bodies)
        sources.add("one")
        assertEquals(listOf("two", "one"), sources.bodies)
        sources.remove("two")
        sources.remove("one")
        assertTrue(sources.needsShell)
        assertEquals(listOf("+one", "+two", "-one", "+one", "-two", "-one"), events)
    }
}
