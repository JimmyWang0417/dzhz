package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveStoreBackend
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.browser.localStorage

class WebArchiveExportTest {
    @Test
    fun syncReadsAllKeysOnceAndKeepsAccountStoresAndTimestampsSeparate() {
        val backend = archiveStoreBackend()
        val a = keyValueStore("export_probe_a")
        val b = keyValueStore("export_probe_b")
        val score = keyValueStore(ArchiveScoreReport.WEB_STORE)
        val report = """{"at":1700000000000,"grades":[]}"""
        try {
            b.putInt("same.name", 42)
            a.putBoolean("flag", true)
            a.putString("same.name", "007")
            a.putString("same.name#written_at", "1700000000001")
            score.putString(ArchiveScoreReport.WEB_KEY, report)
            val expected = backend.storeNames().mapNotNull(backend::readStore)
            val count = localStorage.length
            val scans = countKeyReads {
                val snapshot = WebArchiveHost.WebSyncSnapshotProvider.snapshot(includeSessions = false)
                assertEquals(expected.filterNot { it.rawName == ArchiveScoreReport.WEB_STORE }, snapshot.stores)
                assertEquals(report, snapshot.files.single { it.relPath == ArchiveScoreReport.CANONICAL_REL }.content)
                val first = snapshot.stores.single { it.rawName == "export_probe_a" }
                assertEquals(StoreValue.B(true), first.keys["flag"])
                assertEquals(StoreValue.S("007"), first.keys["same.name"])
                assertEquals(1700000000001L, first.writtenAt["same.name"])
                assertEquals(StoreValue.I(42), snapshot.stores.single { it.rawName == "export_probe_b" }.keys["same.name"])
            }
            assertEquals(count, scans)
        } finally {
            a.clear()
            b.clear()
            score.clear()
        }
    }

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

// 同步执行的探针，仅在本次快照期间统计 localStorage.key 的跨端调用。
@OptIn(kotlin.js.ExperimentalWasmJsInterop::class)
@JsFun("""(read) => {
    const original = Storage.prototype.key;
    let calls = 0;
    Storage.prototype.key = function(i) {
        if (this === localStorage) calls++;
        return original.call(this, i);
    };
    try { read(); return calls; }
    finally { Storage.prototype.key = original; }
}""")
private external fun countKeyReads(read: () -> Unit): Int
