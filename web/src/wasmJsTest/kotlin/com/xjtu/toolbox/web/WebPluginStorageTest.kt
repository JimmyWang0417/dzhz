package com.xjtu.toolbox.web

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.plugin.PluginStorageQuotaStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebPluginStorageTest {
    @Test
    fun partialStagingFailureKeepsPublishedLocalStorageAndAllowsRetry() {
        val id = "plugin.webstorageprobe"
        val store = PluginStorageQuotaStore(id)
        store.clear()
        try {
            store.write("saved", "original")
            val active = keyValueStore(store.storeName)
            val incoming = linkedMapOf("first" to "1", "second" to "2")
            assertFailsWith<UnsupportedOperationException> { active.replaceAllDurably(incoming) }
            assertEquals("original", store.read("saved"))

            val interrupted = PluginStorageQuotaStore(id, storeFactory = { name ->
                val web = keyValueStore(name)
                object : KeyValueStore by web {
                    override fun putStringDurably(key: String, value: String?) {
                        check(key != "second") { "quota" }
                        web.putStringDurably(key, value)
                    }
                }
            })
            assertFailsWith<IllegalStateException> { interrupted.importEntries(incoming, replace = true) }
            val reopened = PluginStorageQuotaStore(id)
            assertEquals("original", reopened.read("saved"))
            assertNull(reopened.read("first"))
            reopened.importEntries(mapOf("retry" to "ok"), replace = false)
            assertEquals(listOf("retry", "saved"), store.keys())
            assertEquals("ok", store.read("retry"))
            reopened.importEntries(emptyMap(), replace = true)
            assertTrue(store.keys().isEmpty())
        } finally {
            store.clear()
        }
    }
}
