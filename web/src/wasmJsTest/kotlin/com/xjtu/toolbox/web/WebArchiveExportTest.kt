package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebArchiveExportTest {
    @Test
    fun `带逗号的字符串原样导出，不当成集合`() {
        val store = keyValueStore("export_probe")
        val json = """[{"id":"b","title":"交作业,带草稿"},{"id":"a","title":"还书"}]"""
        store.putString("items", json)
        store.putString("order", "home,schedule,home")
        store.putString("code", "007")
        try {
            val keys = archiveStoreBackend().readStore("export_probe")!!.keys
            assertEquals(StoreValue.S(json), keys["items"])
            assertEquals(StoreValue.S("home,schedule,home"), keys["order"])
            assertEquals(StoreValue.S("007"), keys["code"])
        } finally {
            store.clear()
        }
    }

    @Test
    fun `访问令牌只跟着发给本机 serve 的请求`() {
        val origin = "https://192.168.1.5:8443"
        assertTrue(isServeOrigin("$origin/api/status", origin))
        assertTrue(isServeOrigin("/api/status", origin))
        assertFalse(isServeOrigin("https://api.github.com/graphql", origin))
        assertFalse(isServeOrigin("https://192.168.1.5:8443.example.com/api", origin))
    }
}
