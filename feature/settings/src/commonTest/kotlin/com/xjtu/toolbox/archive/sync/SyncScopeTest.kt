package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject

/** 各端只说明自己有哪些账号、认识哪些数据，其余内容由引擎在云端原样留着。 */
class SyncScopeTest {
    private val a = ArchiveAccount("2210000001", "_2210000001", "UNDERGRADUATE", 1_000L)
    private val b = ArchiveAccount("2210000002", "_2210000002", "UNDERGRADUATE", 1_000L)
    private val zip = JsonZipCodec()
    private val transport = FakeSyncTransport()

    @Test
    fun friendTimetableKeysStayWithTheirAccountAcrossSuffixFormats() {
        val remote = "student-1"
        val local = listOf(a)
        val scope = SyncScope(AccountDevice(local), local, listOf(a.accountId, remote))
        for (prefix in listOf("list", "overlay")) {
            assertFalse(scope.ownsKey("friend_timetables", prefix + AccountContext.scheduleSuffix(remote)))
            assertFalse(scope.ownsKey("friend_timetables", prefix + AccountContext.suffixFor(remote)))
            assertTrue(scope.ownsKey("friend_timetables", prefix + AccountContext.scheduleSuffix(a.accountId)))
            assertTrue(scope.ownsKey("friend_timetables", prefix + AccountContext.scheduleSuffix("student_1")))
        }
    }

    private fun engine(provider: SyncSnapshotProvider): UnifiedSyncEngine {
        var now = 1_760_000_000_000L
        return UnifiedSyncEngine(
            formFactor = DeviceFormFactor.MOBILE_COMPACT,
            deviceId = "phone",
            transport = transport,
            loadConfig = { WebDavConfig("https://dav.example.com", "dzhz-sync", "alice", "dummy-pw") },
            loadOptions = { SyncOptions(enabled = true, wifiOnly = false) },
            provider = provider,
            zipCodec = zip,
            baselineStorage = MemoryBaselineStorage(),
            rollbackStorage = MemoryRollbackStorage(),
            nowMs = { now++ },
        )
    }

    private suspend fun UnifiedSyncEngine.sync() {
        val outcome = syncNow(SyncTrigger.MANUAL_SYNC, force = true)
        assertTrue(outcome is SyncOutcome.Synced || outcome is SyncOutcome.UpToDate, outcome.toString())
    }

    private fun state() = checkNotNull(SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes))

    private suspend fun cloud(): Map<String, String> =
        zip.decode(transport.objects.getValue(state().sharedPath).bytes).mapValues { it.value.decodeToString() }

    private fun AccountDevice.set(store: String, key: String, value: String) {
        stores[store] = StoreSnapshot(store, mapOf(key to StoreValue.S(value)))
    }

    @Test
    fun `本机不认识的存储不写进本机，连续同步后仍在云端`() = runTest {
        val other = AccountDevice(listOf(a)).apply { set("desktop_only", "k", "v"); set("app_settings", "dark_mode", "dark") }
        engine(other).sync()
        val device = AccountDevice(listOf(a))
        val picky = object : SyncSnapshotProvider by device {
            override fun acceptsStore(base: String, suffix: String) = base != "desktop_only"
        }
        val engine = engine(picky)
        repeat(2) {
            device.set("app_settings", "skin_id", "第$it 次")
            engine.sync()
        }
        assertFalse("desktop_only" in device.stores)
        assertTrue(ArchivePaths.storePath("desktop_only", "") in cloud())
        assertTrue("desktop_only" in ArchiveCodec.decodeManifest(cloud().getValue("manifest.json")).stores)
    }

    @Test
    fun `写不进本机的文件不算本机删的`() = runTest {
        val path = "schedule/exam.json"
        engine(AccountDevice(listOf(a)).apply { files[a.suffix to path] = "{}" }).sync()
        val device = AccountDevice(listOf(a))
        val refusing = object : SyncSnapshotProvider by device {
            override fun importTarget(): ArchiveImportTarget = object : ArchiveImportTarget by device.importTarget() {
                override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? =
                    if (relPath == path) null else content
            }
        }
        val engine = engine(refusing)
        repeat(2) { engine.sync() }
        assertEquals("{}", cloud()[ArchivePaths.filePath(a.suffix, path)])
    }

    @Test
    fun `自建日程解不开时停止同步，云端不动`() = runTest {
        val row = """{"accountId":"${a.accountId}","termCode":"2026-2027-1","courseName":"自习","dayOfWeek":1,""" +
            """"startSection":1,"endSection":2,"weekBits":"1","createdAt":5}"""
        val device = AccountDevice(listOf(a)).apply {
            rows = listOf(AppJson.parseToJsonElement(row) as JsonObject)
        }
        var broken = false
        val provider = object : SyncSnapshotProvider by device {
            override fun snapshot(includeSessions: Boolean): SyncSourceSnapshot {
                val raw = if (broken) "[{" else "[$row]"
                val text = ArchiveRowFamilies.rowsForArchive(ArchiveRowFamilies.Family.CUSTOM_COURSES, raw)
                return SyncSourceSnapshot(
                    listOf(a), emptyList(), listOfNotNull(text?.let { ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, it) }),
                )
            }
        }
        val engine = engine(provider)
        engine.sync()
        val before = transport.objects.getValue(SyncPaths.STATE_FILE).etag
        broken = true
        assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC, force = true))
        assertEquals(before, transport.objects.getValue(SyncPaths.STATE_FILE).etag)
    }

    @Test
    fun `没有账号后缀的对话和课表各端读不回来，默认不认识`() {
        val device = AccountDevice(listOf(a))
        for (path in listOf("agent_sessions/convo_1.json", "schedule/exam.json", ArchiveBinaryPaths.CUSTOM_AVATAR_REL)) {
            assertFalse(device.acceptsFile("", path), path)
            assertTrue(device.acceptsFile(a.suffix, path), path)
        }
        assertTrue(device.acceptsFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertFalse(device.acceptsFile(a.suffix, ArchiveRowFamilies.CUSTOM_COURSES_REL))
    }

    @Test
    fun `从旧单包迁移时，没登录的账号的头像和同节次的预约都带过来`() = runTest {
        fun appointment(start: Int) = """{"accountId":"${b.accountId}","termCode":"2026-2027-1","courseName":"预约","dayOfWeek":1,""" +
            """"startSection":1,"endSection":1,"weekBits":"1","createdAt":5,"startMinuteOfDay":$start,"endMinuteOfDay":${start + 10}}"""
        val avatar = byteArrayOf(1, 2, 3)
        val legacy = StoreArchive.exportBinary(
            accounts = listOf(a, b), createdBy = "android", appVersion = "5.1.0", stores = emptyList(),
            files = listOf(ArchiveFile("", ArchiveRowFamilies.CUSTOM_COURSES_REL, "[${appointment(480)},${appointment(495)}]")),
            binaryFiles = listOf(ArchiveBinaryFile(b.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL, avatar)),
            now = 1_000L,
        )
        transport.putDirect(SyncPaths.LEGACY_ARCHIVE_FILE, zip.encode(legacy))
        val device = AccountDevice(listOf(a))
        engine(device).sync()

        assertTrue(device.rows.isEmpty())
        assertTrue(device.avatars.isEmpty())
        assertEquals(Sha256.hex(avatar), state().blobs.values.single().sha256)
        assertTrue(SyncPaths.blobPath(Sha256.hex(avatar)) in transport.objects)
        val rows = cloud().getValue(ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL))
        assertTrue("480" in rows && "495" in rows)
        // 旧版客户端分不清这两条，不能让它接着写
        assertEquals(MINUTE_SYNC_VERSION, state().schemaVersion)
        assertEquals(2, ArchiveCodec.decodeManifest(cloud().getValue("manifest.json")).version)
    }

    @Test
    fun `整段存着自建日程的存储不按键同步，预览也不拿它盖掉按行存的`() = runTest {
        val store = ArchiveRowFamilies.Family.CUSTOM_COURSES.key
        engine(AccountDevice(listOf(a)).apply { set("app_settings", "dark_mode", "dark") }).sync()
        // 旧桌面版写上去的那一份
        val old = state()
        val entries = zip.decode(transport.objects.getValue(old.sharedPath).bytes)
        val blob = ArchiveCodec.encodeStore(StoreSnapshot(store, mapOf(store to StoreValue.S("[]"))), store, "").encodeToByteArray()
        val row = """{"accountId":"${a.accountId}","termCode":"2026-2027-1","courseName":"自习","dayOfWeek":1,""" +
            """"startSection":1,"endSection":2,"weekBits":"1","createdAt":5}"""
        val rows = ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL) to "[$row]".encodeToByteArray()
        val bytes = zip.encode(entries + (ArchivePaths.storePath(store, "") to blob) + rows)
        transport.putDirect("shared/snapshot-2-desktop.zip", bytes)
        transport.putDirect(
            SyncPaths.STATE_FILE,
            AppJson.encodeToString(
                old.copy(rev = 2L, sharedPath = "shared/snapshot-2-desktop.zip", sharedSha256 = Sha256.hex(bytes)),
            ).encodeToByteArray(),
        )
        val device = AccountDevice(listOf(a)).apply { set(store, store, "[1]") }
        val engine = engine(device)
        repeat(2) {
            device.set("app_settings", "skin_id", "第$it 次")
            engine.sync()
        }
        assertEquals(1, device.rows.size)
        assertEquals(StoreValue.S("[1]"), device.stores.getValue(store).keys[store])
        assertEquals(blob.decodeToString(), cloud()[ArchivePaths.storePath(store, "")])
        assertFalse(ArchivePaths.storePath(store, "") in zip.decode(engine.downloadForPreview().getOrThrow()))

        device.rows = emptyList()
        repeat(2) {
            device.set("app_settings", "skin_id", "删完第$it 次")
            engine.sync()
            assertFalse(ArchivePaths.storePath(store, "") in zip.decode(engine.downloadForPreview().getOrThrow()))
        }
    }

    @Test
    fun `同步关着对话时，别的账号的对话基线也要去掉`() {
        val scope = SyncScope(AccountDevice(listOf(a)), listOf(a), listOf(b.accountId))
        val mine = SyncValueCodec.fileKey(a.suffix, "agent_sessions/convo_1.json")
        val theirs = SyncValueCodec.fileKey(b.suffix, "agent_sessions/convo_1.json")
        val base = SyncBaseline(files = mapOf(mine to "h", theirs to "h"), localAccountIds = listOf(a.accountId))
        assertEquals(mapOf(mine to "h"), scope.rebase(base, SyncBundle(), SyncBundle()).files)
    }

    @Test
    fun `账号从本机移除后，书架里少掉的书不算用户删的`() {
        val shelf = ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val key = SyncValueCodec.entryKey(shelf, "1001")
        val remote = SyncBundle(files = listOf(ArchiveFile("", shelf, """[{"ssno":"1001"}]""")))
        val base = SyncBaseline(rowHashes = mapOf(key to "h"), localAccountIds = listOf(a.accountId, b.accountId))
        fun rebased(saved: List<ArchiveAccount>) =
            SyncScope(AccountDevice(saved), saved, emptyList()).rebase(base, SyncBundle(), remote).rowHashes
        assertEquals(emptyMap(), rebased(listOf(a)))
        assertEquals(base.rowHashes, rebased(listOf(a, b)))
    }

    @Test
    fun `基线的复合键能拆回去`() {
        for ((space, item) in listOf("" to "a/b.json", "_1" to "x", "store/with:odd" to "key/with:odd")) {
            assertEquals(space to item, SyncValueCodec.splitEntryKey(SyncValueCodec.entryKey(space, item)))
        }
        for (broken in listOf("", "x/y", "9:x/y", ":x/y")) assertNull(SyncValueCodec.splitEntryKey(broken))
    }
}
