package com.xjtu.toolbox.archive

import android.app.Application
import com.xjtu.toolbox.data.installRecordStorage
import com.xjtu.toolbox.data.readSessionIndex
import com.xjtu.toolbox.data.uninstallRecordStorage
import com.xjtu.toolbox.platform.initAndroidPlatform
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RecordArchiveTest {
    private lateinit var app: Application

    @Before fun setup() {
        app = RuntimeEnvironment.getApplication()
        initAndroidPlatform(app)
        installRecordStorage(app)
    }

    @After fun close() {
        uninstallRecordStorage()
    }

    @Test fun archiveSeesRoomOnlyKeysAndMirrorRemoval() {
        val store = "self_todos_42"
        val value = StoreValue.S("""[{"id":"test"}]""")
        val target = AppArchiveImportTarget.of(app)
        target.putKey(store, "data", value, null)
        val export = AppArchiveUx.stores(app)
        assertEquals(1, export.storeNames().count { it == store })
        assertEquals(value, export.readStore(store)?.keys?.get("data"))
        assertEquals(value, target.readStore(store)?.keys?.get("data"))
        assertTrue(target.removeKey(store, "data"))
        assertNull(export.readStore(store)?.keys?.get("data"))
    }

    @Test fun deadlineArchiveKeepsBothKeysAndDeletesOnlyTheSelectedVersion() {
        val store = "lms_due_42"
        val target = AppArchiveImportTarget.of(app)
        val export = AppArchiveUx.stores(app)
        val legacy = StoreValue.S("""[{"activityId":3}]""")
        val current = StoreValue.S("""[{"activityId":3,"deadlineNotificationAt":42}]""")
        target.putKey(store, "lms_due_items", legacy, null)
        target.putKey(store, "lms_due_items_v2", current, null)
        val snapshot = checkNotNull(export.readStore(store))
        assertEquals(legacy, snapshot.keys["lms_due_items"])
        assertEquals(current, snapshot.keys["lms_due_items_v2"])
        assertTrue(target.removeKey(store, "lms_due_items"))
        assertNull(export.readStore(store)?.keys?.get("lms_due_items"))
        assertEquals(current, target.readStore(store)?.keys?.get("lms_due_items_v2"))
    }

    @Test fun virtualIndexFollowsArchivePathsAndAccountBoundaries() {
        val target = AppArchiveImportTarget.of(app)
        val export = AndroidFileBackend(app.filesDir, app.cacheDir, ::readSessionIndex)
        val rel = "agent_sessions/index.json"
        val content = """[{"id":"session"}]"""
        target.putFile("_42", rel, content)
        assertEquals(listOf(rel), export.list("_42", "agent_sessions"))
        assertEquals(content, export.read("_42", rel))
        assertEquals(content, target.readFile("_42", rel))
        assertNull(target.readFile("_43", rel))
        assertFalse(export.list("../", "agent_sessions").contains(rel))
        assertTrue(target.listFiles("_42", "agent_sessions").contains(rel))
        assertTrue(target.removeFile("_42", rel))
        assertNull(export.read("_42", rel))
        assertFalse(target.listFiles("_42", "agent_sessions").contains(rel))
    }

    @Test fun calendarSyncAndAgentSharesRoundTripThroughRoom() {
        val calStore = "calendar_sync_MjAyNjAwMDE"
        val sharesStore = "agent_shares_42"
        val uuid = "550e8400-e29b-41d4-a716-446655440000"
        val materials = StoreValue.S("""[{"id":1,"text":"摘录","images":[],"updatedAt":100}]""")
        val target = AppArchiveImportTarget.of(app)
        val export = AppArchiveUx.stores(app)
        target.putKey(calStore, "namespace", StoreValue.S(uuid), null)
        assertEquals(StoreValue.S(uuid), target.readStore(calStore)?.keys?.get("namespace"))
        assertTrue(target.removeKey(calStore, "namespace"))
        assertNull(target.readStore(calStore)?.keys?.get("namespace"))

        target.putKey(sharesStore, "materials", materials, null)
        assertEquals(materials, export.readStore(sharesStore)?.keys?.get("materials"))
        assertEquals(materials, target.readStore(sharesStore)?.keys?.get("materials"))
        assertTrue(target.removeKey(sharesStore, "materials"))
        assertNull(export.readStore(sharesStore)?.keys?.get("materials"))
    }
}
