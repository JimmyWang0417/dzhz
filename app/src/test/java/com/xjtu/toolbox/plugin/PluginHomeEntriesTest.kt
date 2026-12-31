package com.xjtu.toolbox.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginHomeEntriesTest {
    private fun manifest(type: String) = PluginManifest(
        id = "top.dzhz.$type",
        name = type,
        versionCode = 1,
        type = type,
    )

    @Test
    fun androidHomeEntriesHideUnopenableJsPlugins() {
        assertFalse(androidSupportsHomeEntry(manifest("js")))
        assertTrue(androidSupportsHomeEntry(manifest("dex")))
        assertTrue(androidSupportsHomeEntry(manifest("web")))
    }
}
