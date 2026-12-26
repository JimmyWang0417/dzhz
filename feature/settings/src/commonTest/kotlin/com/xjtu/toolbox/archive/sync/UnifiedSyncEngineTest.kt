package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveInspection
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.archive.archiveSourceOfBytes
import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavNotFoundException
import com.xjtu.toolbox.core.net.webdav.WebDavObjectResult
import com.xjtu.toolbox.core.net.webdav.WebDavPreconditionFailedException
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.Sha256
import io.ktor.http.ContentType
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalEncodingApi::class)
class UnifiedSyncEngineTest {

    private val account = ArchiveAccount("2210000001", "_2210000001", "UNDERGRADUATE", 1_000L)
    private val config = WebDavConfig("https://dav.example.com", "dzhz-sync", "alice", "dummy-pw")
    private val options = SyncOptions(enabled = true, wifiOnly = false)
    private val fakeZip = JsonZipCodec()

    @Test
    fun eachBundleTakesOneFreshSnapshotAndStillFiltersSessions() {
        val requested = mutableListOf<Boolean>()
        val file = ArchiveFile(account.suffix, "agent_sessions/convo_1.json", "{}")
        val provider = object : SyncSnapshotProvider by FakeHost(emptyList()) {
            override fun snapshot(includeSessions: Boolean): SyncSourceSnapshot {
                requested += includeSessions
                return SyncSourceSnapshot(listOf(account), emptyList(), listOf(file))
            }
        }
        val withoutSessions = SyncBundleBuilder.buildLocalBundle(provider, options.copy(syncSessions = false))
        val withSessions = SyncBundleBuilder.buildLocalBundle(provider, options.copy(syncSessions = true))
        assertEquals(listOf(false, true), requested)
        assertEquals(listOf(account), withoutSessions.accounts)
        assertTrue(withoutSessions.files.isEmpty())
        assertEquals(listOf(file), withSessions.files)
    }

    @Test
    fun `首次推送与无变更 UpToDate 快速路径不重下快照，且凭据零泄露`() = runTest {
        val transport = FakeSyncTransport()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "home_layout" to StoreValue.S("cards"))))
            seed(StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S("never-upload"))))
            seed(StoreSnapshot(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, mapOf("password" to StoreValue.S("dav-secret"))))
            seed(StoreSnapshot(ArchiveRegistry.WEBDAV_SYNC_STORE, mapOf("token" to StoreValue.S("sync-meta"))))
            seed(StoreSnapshot(ArchiveRegistry.WRITTEN_AT_STORE, mapOf("k" to StoreValue.L(123L))))
            seed(StoreSnapshot("cookies_normal_2210000001", mapOf("c" to StoreValue.S("cookie-val"))))
            seed(StoreSnapshot("agent_config_secure_2210000001", mapOf("api_key" to StoreValue.S("dummy-api-token"))))
        }
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "mobile-001")

        val first = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(1L, first.rev)
        assertTrue(first.uploaded)
        assertTrue(transport.objects.containsKey(SyncPaths.STATE_FILE))
        val state = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val profileRef = state.profiles.getValue("mobile-compact")
        assertTrue(profileRef.path.startsWith("profiles/mobile-compact-") && profileRef.path.endsWith(".json"))
        assertTrue(transport.objects.containsKey(profileRef.path))
        assertTrue(transport.objects.keys.any { it.startsWith("shared/snapshot-1-") })

        // Assert zero credential leakage across every uploaded object and decoded snapshot entry
        val forbiddenMarkers = listOf(
            "never-upload", "dav-secret", "sync-meta", "cookie-val", "dummy-api-token",
            "xjtu_credentials", "webdav_credentials", "webdav_sync", "archive_written_at",
            "cookies_normal", "agent_config_secure",
        )
        transport.objects.forEach { (path, entry) ->
            val raw = entry.bytes.decodeToString()
            forbiddenMarkers.forEach { marker ->
                assertFalse(marker in raw, "Uploaded object $path leaked forbidden marker: $marker")
            }
            if (path.endsWith(".zip")) {
                fakeZip.decode(entry.bytes).forEach { (entryPath, entryBytes) ->
                    val entryText = entryBytes.decodeToString()
                    forbiddenMarkers.forEach { marker ->
                        assertFalse(marker in entryPath || marker in entryText, "Snapshot entry $entryPath leaked: $marker")
                    }
                }
            }
        }

        transport.getPaths.clear()
        val second = assertIs<SyncOutcome.UpToDate>(engine.syncNow(SyncTrigger.AUTO_APP_START))
        assertEquals(1L, second.rev)
        assertEquals(listOf(SyncPaths.STATE_FILE), transport.getPaths)
    }

    @Test
    fun `默认培养方案跨端更新和清除只影响对应账号 抵扣确认和其他账号保持独立`() = runTest {
        val other = ArchiveAccount("other", "_other", "UNDERGRADUATE", 1_000L)
        val accounts = listOf(account, other)
        fun key(id: String) = "default_plan_" + Sha256.hex(id)
        fun plan(name: String) = StoreValue.S("""{"code":"$name","name":"方案$name","college":"学院","grade":"2026"}""")
        val first = StoreSnapshot(
            "degree" + account.suffix,
            mapOf(key(account.accountId) to plan("A"), "confirmed" to StoreValue.S("抵扣")),
        )
        val second = StoreSnapshot("degree" + other.suffix, mapOf(key(other.accountId) to plan("B")))
        // 未登记的后缀不会被 ArchiveNames.split 拆开，分类必须仍按核心同步处理。
        val fallback = StoreSnapshot("degree_extra", mapOf(key("extra") to plan("C")))
        val transport = FakeSyncTransport()
        val phone = FakeHost(accounts).apply {
            seed(first)
            seed(second)
            seed(fallback)
        }
        val desktop = FakeHost(accounts)
        val phoneEngine = engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "phone")
        val desktopEngine = engineFor(transport, desktop, DeviceFormFactor.DESKTOP_WEB, "desktop")
        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        val entries = fakeZip.decode(transport.objects.entries.single { it.key.startsWith("shared/") }.value.bytes)
        val published = entries.getValue(ArchivePaths.storePath("degree", account.suffix))
        assertEquals(first, ArchiveCodec.decodeStore(published.decodeToString()).snapshot)
        assertIs<SyncOutcome.Synced>(desktopEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        for (store in listOf(first, second, fallback)) assertEquals(store, desktop.store(store.rawName))

        val changed = first.copy(keys = first.keys + (key(account.accountId) to plan("D")))
        desktop.seed(changed)
        assertIs<SyncOutcome.Synced>(desktopEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(changed, phone.store(first.rawName))
        val cleared = first.copy(keys = first.keys - key(account.accountId))
        phone.seed(cleared)
        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(desktopEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(cleared, desktop.store(first.rawName))
        for (host in listOf(phone, desktop)) {
            assertEquals(second, host.store(second.rawName))
            assertEquals(fallback, host.store(fallback.rawName))
        }
        assertIs<SyncOutcome.UpToDate>(desktopEngine.syncNow(SyncTrigger.AUTO_APP_START))
    }

    @Test
    fun `没有抵扣记录时清除唯一的默认方案 整个存储消失也能同步删除`() = runTest {
        val name = "degree" + account.suffix
        val key = "default_plan_" + Sha256.hex(account.accountId)
        val onlyPlan = StoreSnapshot(name, mapOf(key to StoreValue.S("""{"code":"A","name":"方案甲"}""")))
        val transport = FakeSyncTransport()
        val phone = FakeHost(listOf(account)).apply { seed(onlyPlan) }
        val desktop = FakeHost(listOf(account))
        val phoneEngine = engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "phone")
        val desktopEngine = engineFor(transport, desktop, DeviceFormFactor.DESKTOP_WEB, "desktop")
        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(desktopEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(onlyPlan, desktop.store(name))

        phone.removeStoreDirect(name)
        assertTrue(phone.readStores().isEmpty())
        assertTrue(assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC)).uploaded)
        assertIs<SyncOutcome.Synced>(desktopEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(desktop.store(name)?.keys.isNullOrEmpty())
        assertIs<SyncOutcome.UpToDate>(desktopEngine.syncNow(SyncTrigger.AUTO_APP_START))
        assertIs<SyncOutcome.UpToDate>(phoneEngine.syncNow(SyncTrigger.AUTO_APP_START))
        assertTrue(phone.readStores().isEmpty())
    }

    @Test
    fun `Pull-Before-Push 合并两端修改并递增 rev`() = runTest {
        val transport = FakeSyncTransport()
        val phone = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        }
        val tablet = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("skin_id" to StoreValue.S("aurora"))))
        }
        val phoneEngine = engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "phone-01")
        val tabletEngine = engineFor(transport, tablet, DeviceFormFactor.TABLET_WIDE, "tablet-01")

        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        val tabletRes = assertIs<SyncOutcome.Synced>(tabletEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(2L, tabletRes.rev)
        assertEquals(StoreValue.S("dark"), tablet.store("app_settings")?.keys?.get("dark_mode"))
        assertEquals(StoreValue.S("aurora"), tablet.store("app_settings")?.keys?.get("skin_id"))

        val phoneRes = assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertFalse(phoneRes.uploaded)
        assertEquals(StoreValue.S("aurora"), phone.store("app_settings")?.keys?.get("skin_id"))
    }

    @Test
    fun `412 乐观锁冲突自动重试并在第 2 次重试成功`() = runTest {
        val transport = FakeSyncTransport().apply { stateConflictBudget = 2 }
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        }
        val engine = engineFor(transport, host, DeviceFormFactor.DESKTOP_WEB, "desktop01")
        val outcome = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(1L, outcome.rev)
        assertEquals(3, transport.statePutAttempts)
    }

    @Test
    fun `旧版 dzhz-archive_zip 平滑迁移且保留旧文件，preview 可正常解包`() = runTest {
        val transport = FakeSyncTransport()
        val legacyEntries = StoreArchive.exportBinary(
            accounts = listOf(account),
            createdBy = "android",
            appVersion = "5.1.0",
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf("dark_mode" to StoreValue.S("dark"), "home_layout" to StoreValue.S("classic")),
                ),
            ),
            now = 1_000L,
        )
        transport.putDirect(SyncPaths.LEGACY_ARCHIVE_FILE, fakeZip.encode(legacyEntries))
        val host = FakeHost(listOf(account))
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "mig-0001")

        val migrated = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(migrated.migratedLegacy)
        assertEquals(1L, migrated.rev)
        assertTrue(transport.objects.containsKey(SyncPaths.LEGACY_ARCHIVE_FILE))
        assertTrue(transport.objects.containsKey(SyncPaths.STATE_FILE))
        assertEquals(StoreValue.S("dark"), host.store("app_settings")?.keys?.get("dark_mode"))
        assertEquals(StoreValue.S("classic"), host.store("app_settings")?.keys?.get("home_layout"))

        val previewBytes = engine.downloadForPreview().getOrThrow()
        val inspected = assertIs<ArchiveInspection.Ok>(StoreArchive.inspect(archiveSourceOfBytes(fakeZip.decode(previewBytes))))
        assertEquals(1, inspected.manifest.version)
    }

    @Test
    fun `Blob 去重不重传未变媒体且旧快照只保留最近 2 个 rev`() = runTest {
        val transport = FakeSyncTransport()
        val avatar = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
        val wallpaper = Base64.Default.encode(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 5, 6, 7, 8))
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("v1"), "home_wallpaper_image" to StoreValue.S(wallpaper))))
            seedBinary(account.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL, avatar)
        }
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "dedup-01")

        val r1 = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(2, r1.blobsUploaded)
        val blobPutsAfterR1 = transport.putPaths.count { it.startsWith("blobs/") }

        host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("v2"), "home_wallpaper_image" to StoreValue.S(wallpaper))))
        val r2 = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(0, r2.blobsUploaded)
        assertEquals(blobPutsAfterR1, transport.putPaths.count { it.startsWith("blobs/") })

        host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("v3"), "home_wallpaper_image" to StoreValue.S(wallpaper))))
        val r3 = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(3L, r3.rev)
        val snapshots = transport.objects.keys.filter { it.startsWith("shared/snapshot-") }.sorted()
        assertEquals(2, snapshots.size)
        assertTrue(snapshots.none { it.startsWith("shared/snapshot-1-") })
    }

    @Test
    fun `401 熔断返回 PausedAuthError，undoLastAutoSync 恢复，copyProfileLayoutFrom 仅复制槽位键`() = runTest {
        val authFailTransport = FakeSyncTransport().apply { failNextWith = IllegalStateException("WebDAV 鉴权失败（HTTP 401）") }
        val host = FakeHost(listOf(account))
        val authEngine = engineFor(authFailTransport, host, DeviceFormFactor.MOBILE_COMPACT, "auth-01")
        val paused = assertIs<SyncOutcome.PausedAuthError>(authEngine.syncNow(SyncTrigger.AUTO_APP_START))
        assertEquals(401, paused.statusCode)

        val transport = FakeSyncTransport()
        val tablet = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("tablet-dark"), "home_layout" to StoreValue.S("classic"), "bottom_bar_tabs" to StoreValue.S("a,b"))))
        }
        val phone = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("phone-light"), "home_layout" to StoreValue.S("cards"))))
        }
        val tabletEngine = engineFor(transport, tablet, DeviceFormFactor.TABLET_WIDE, "tab-01")
        val phoneEngine = engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "pho-01")
        assertIs<SyncOutcome.Synced>(tabletEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(phoneEngine.syncNow(SyncTrigger.MANUAL_SYNC))

        // Phone layout stays isolated after sync
        assertEquals(StoreValue.S("cards"), phone.store("app_settings")?.keys?.get("home_layout"))
        assertTrue(phoneEngine.listRemoteProfiles().getOrThrow().containsKey("tablet-wide"))

        phoneEngine.copyProfileLayoutFrom(DeviceFormFactor.TABLET_WIDE).getOrThrow()
        assertEquals(StoreValue.S("classic"), phone.store("app_settings")?.keys?.get("home_layout"))
        assertEquals(StoreValue.S("a,b"), phone.store("app_settings")?.keys?.get("bottom_bar_tabs"))
        assertTrue(phoneEngine.canUndoLastSync())

        phoneEngine.undoLastAutoSync().getOrThrow()
        assertEquals(StoreValue.S("cards"), phone.store("app_settings")?.keys?.get("home_layout"))
        assertEquals(null, phone.store("app_settings")?.keys?.get("bottom_bar_tabs"))
    }

    @Test
    fun `畸形 store 导致同步失败而不删本地数据`() = runTest {
        val transport = FakeSyncTransport()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"))))
        }
        val baselineStorage = MemoryBaselineStorage()
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "badstore1", baselineStorage)
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))

        val prevState = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val badSnapshot = mapOf(
            "manifest.json" to StoreArchive.exportBinary(listOf(account), "other", "1.0", emptyList(), now = 2_000L).getValue("manifest.json"),
            "global/stores/app_settings.json" to """{"store":"app_settings","keys":{"k":{"t":"unknown_tag","v":1}}}""".encodeToByteArray(),
        )
        val badPath = SyncPaths.sharedSnapshotPath(2L, "other01")
        val badBytes = fakeZip.encode(badSnapshot)
        transport.putDirect(badPath, badBytes)
        transport.putDirect(
            SyncPaths.STATE_FILE,
            AppJson.encodeToString(
                prevState.copy(rev = 2L, sharedPath = badPath, sharedSha256 = com.xjtu.toolbox.util.Sha256.hex(badBytes)),
            ).encodeToByteArray(),
        )

        val failed = assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(failed.message.contains("远端存储解码失败"), failed.message)
        assertEquals(StoreValue.S("light"), host.store("app_settings")?.keys?.get("dark_mode"))
    }

    @Test
    fun `缺失远端 profile 或 blob 时同步和预览均失败`() = runTest {
        val transport = FakeSyncTransport()
        val avatar = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 9, 8, 7)
        val seedHost = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "home_layout" to StoreValue.S("cards"))))
            seedBinary(account.suffix, ArchiveBinaryPaths.CUSTOM_AVATAR_REL, avatar)
        }
        val seedEngine = engineFor(transport, seedHost, DeviceFormFactor.MOBILE_COMPACT, "seed001")
        assertIs<SyncOutcome.Synced>(seedEngine.syncNow(SyncTrigger.MANUAL_SYNC))

        val state = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val blobPath = SyncPaths.blobPath(state.blobs.values.first().sha256)
        val savedBlob = transport.objects.remove(blobPath)!!

        val readerHost = FakeHost(listOf(account))
        val readerEngine = engineFor(transport, readerHost, DeviceFormFactor.MOBILE_COMPACT, "read001")
        assertIs<SyncOutcome.Failed>(readerEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(readerEngine.downloadForPreview().isFailure)

        transport.objects[blobPath] = savedBlob
        val profilePath = state.profiles.getValue("mobile-compact").path
        transport.objects.remove(profilePath)
        assertIs<SyncOutcome.Failed>(readerEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(readerEngine.downloadForPreview().isFailure)
    }

    @Test
    fun `score_report 通过 fileRelPath 与 fileContent 归一后再记录回滚和落盘`() = runTest {
        val transport = FakeSyncTransport()
        val wrapper = """{"at":1000,"grades":[{"course":"数学"}]}"""
        val bare = """[{"course":"数学"}]"""
        val remoteHost = FakeHost(listOf(account)).apply {
            seedFile(account.suffix, "schedule/score_report.json", wrapper)
        }
        assertIs<SyncOutcome.Synced>(engineFor(transport, remoteHost, DeviceFormFactor.MOBILE_COMPACT, "rem001").syncNow(SyncTrigger.MANUAL_SYNC))

        val localHost = FakeHost(
            accountList = listOf(account),
            fileRelPathHook = { _, accountId, relPath ->
                if (relPath == "schedule/score_report.json" && accountId != null) "schedule/score_report_$accountId.json" else relPath
            },
            fileContentHook = { _, _, relPath, content ->
                if (relPath == "schedule/score_report.json") bare else content
            },
        ).apply {
            seedFile(account.suffix, "schedule/score_report_${account.accountId}.json", "[]")
        }
        val engine = engineFor(transport, localHost, DeviceFormFactor.MOBILE_COMPACT, "loc001")
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(bare, localHost.file(account.suffix, "schedule/score_report_${account.accountId}.json"))
        assertEquals(null, localHost.file(account.suffix, "schedule/score_report.json"))

        engine.undoLastAutoSync().getOrThrow()
        assertEquals("[]", localHost.file(account.suffix, "schedule/score_report_${account.accountId}.json"))
    }

    @Test
    fun `行族应用与回滚走 applyRowFile 与 deleteRowFile，失败时保留回滚记录`() = runTest {
        val shelfRel = com.xjtu.toolbox.archive.ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val shelfJson = """[{"ssno":"1001","title":"高数"}]"""
        val rollbackStorage = MemoryRollbackStorage()
        val rollbackStore = SyncRollbackStore(rollbackStorage)
        var failRowWrite = false
        val host = FakeHost(
            accountList = listOf(account),
            forbidRawRowPutFile = true,
            failRowApply = { failRowWrite },
        )
        val ok = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(
                base = null,
                local = SyncBundle(accounts = listOf(account)),
                remote = SyncBundle(accounts = listOf(account), files = listOf(ArchiveFile("", shelfRel, shelfJson))),
                config = MergeConfig(DeviceFormFactor.MOBILE_COMPACT),
            ),
        )
        SyncLocalApply.applyLocalChanges(rollbackStore, host, ok, rev = 1L, ts = 100L).getOrThrow()
        assertEquals(1, host.rowApplyCalls)
        assertEquals(shelfJson, host.file("", shelfRel))

        failRowWrite = true
        assertTrue(rollbackStore.popLatest(host.importTarget()).isFailure)
        assertTrue(rollbackStore.canUndo())

        failRowWrite = false
        rollbackStore.popLatest(host.importTarget()).getOrThrow()
        assertEquals(1, host.rowDeleteCalls)
        assertEquals(null, host.file("", shelfRel))
        assertFalse(rollbackStore.canUndo())
    }

    @Test
    fun `undoLastAutoSync 保留基线，使撤回的远端新增在下一次同步中被视作删除`() = runTest {
        val transport = FakeSyncTransport()
        val phone = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        }
        val tablet = FakeHost(listOf(account))
        assertIs<SyncOutcome.Synced>(engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "p1").syncNow(SyncTrigger.MANUAL_SYNC))

        val tabletEngine = engineFor(transport, tablet, DeviceFormFactor.TABLET_WIDE, "t1")
        assertIs<SyncOutcome.Synced>(tabletEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(StoreValue.S("dark"), tablet.store("app_settings")?.keys?.get("dark_mode"))

        tabletEngine.undoLastAutoSync().getOrThrow()
        assertEquals(null, tablet.store("app_settings")?.keys?.get("dark_mode"))

        val afterUndo = assertIs<SyncOutcome.Synced>(tabletEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(afterUndo.uploaded)
        assertEquals(null, tablet.store("app_settings")?.keys?.get("dark_mode"))
    }

    @Test
    fun `removeKey 失败时不推进基线`() = runTest {
        val transport = FakeSyncTransport()
        val hostA = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "skin_id" to StoreValue.S("mint"))))
        }
        val hostB = FakeHost(listOf(account), rejectRemoveKey = true)
        val baselineB = MemoryBaselineStorage()
        val engineA = engineFor(transport, hostA, DeviceFormFactor.MOBILE_COMPACT, "a1")
        val engineB = engineFor(transport, hostB, DeviceFormFactor.TABLET_WIDE, "b1", baselineB)

        assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(engineB.syncNow(SyncTrigger.MANUAL_SYNC))
        val destKey = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        val revBeforeDelete = baselineB.load(destKey)!!.rev

        hostA.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))

        assertIs<SyncOutcome.Failed>(engineB.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(revBeforeDelete, baselineB.load(destKey)!!.rev)
    }

    @Test
    fun `state_json 冲突不覆盖旧 profile，缺 ETag 拒绝无条件 PUT`() = runTest {
        val transport = FakeSyncTransport()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "home_layout" to StoreValue.S("cards"))))
        }
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "imm01")
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        val stateV1 = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val profileV1Path = stateV1.profiles.getValue("mobile-compact").path
        val profileV1Bytes = transport.objects.getValue(profileV1Path).bytes.copyOf()

        host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "home_layout" to StoreValue.S("classic"))))
        transport.stateConflictBudget = 1
        val syncedV2 = assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(2L, syncedV2.rev)
        assertTrue(transport.objects.getValue(profileV1Path).bytes.contentEquals(profileV1Bytes))
        val stateV2 = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val profileV2Path = stateV2.profiles.getValue("mobile-compact").path
        assertTrue(profileV2Path != profileV1Path)

        transport.omitEtagOnGet = true
        host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"), "home_layout" to StoreValue.S("classic"))))
        val attemptsBefore = transport.statePutAttempts
        assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(attemptsBefore, transport.statePutAttempts)
    }

    @Test
    fun `同步期间本地变更在 pull-only 和 push 两条路径均触发重合并而不被覆盖`() = runTest {
        // Pull-only path
        val pullTransport = FakeSyncTransport()
        val other = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
        }
        val local = FakeHost(listOf(account))
        val otherEngine = engineFor(pullTransport, other, DeviceFormFactor.TABLET_WIDE, "oth01")
        val localEngine = engineFor(pullTransport, local, DeviceFormFactor.MOBILE_COMPACT, "loc01")
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))

        other.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")), writtenAt = mapOf("dark_mode" to 10L)))
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))

        var injectedPullEdit = false
        pullTransport.onGetShared = {
            if (!injectedPullEdit) {
                injectedPullEdit = true
                local.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")), writtenAt = mapOf("dark_mode" to 50L)))
            }
        }
        val pullRes = assertIs<SyncOutcome.Synced>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(injectedPullEdit)
        assertTrue(pullRes.uploaded)
        assertEquals(StoreValue.S("light"), local.store("app_settings")?.keys?.get("dark_mode"))

        // Push path
        val pushTransport = FakeSyncTransport()
        val pushHost = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
        }
        val pushEngine = engineFor(pushTransport, pushHost, DeviceFormFactor.MOBILE_COMPACT, "psh01")
        assertIs<SyncOutcome.Synced>(pushEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        pushHost.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")), writtenAt = mapOf("dark_mode" to 10L)))
        var injectedPushEdit = false
        pushTransport.onBeforeStatePut = {
            if (!injectedPushEdit) {
                injectedPushEdit = true
                pushHost.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")), writtenAt = mapOf("dark_mode" to 99L)))
            }
        }
        assertIs<SyncOutcome.Synced>(pushEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(injectedPushEdit)
        assertEquals(StoreValue.S("light"), pushHost.store("app_settings")?.keys?.get("dark_mode"))
    }

    @Test
    fun `会话同步关闭期间远端推进版本后，重新开启必须执行合并而非误判 UpToDate`() = runTest {
        val transport = FakeSyncTransport()
        val convoPath = "agent_sessions/convo_s1.json"
        val indexPath = "agent_sessions/index.json"
        val idxWithOne = """[{"id":"s1","title":"会话1","createdAt":1,"updatedAt":10,"empty":false}]"""
        val convoJson = """{"messages":[{"role":"user","content":"hi"}],"llmHistory":"[]"}"""
        val hostA = FakeHost(listOf(account)).apply {
            seedFile(account.suffix, indexPath, idxWithOne)
            seedFile(account.suffix, convoPath, convoJson)
        }
        val hostB = FakeHost(listOf(account))
        var optionsA = options.copy(syncSessions = true)
        val baseA = MemoryBaselineStorage()
        val engineA = engineFor(transport, hostA, DeviceFormFactor.MOBILE_COMPACT, "sess-a", baseA, loadOptions = { optionsA })
        val engineB = engineFor(transport, hostB, DeviceFormFactor.TABLET_WIDE, "sess-b")

        assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(engineB.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(convoJson, hostB.file(account.suffix, convoPath))

        // Disable session sync on A, delete conversation on B and advance rev
        optionsA = options.copy(syncSessions = false)
        hostB.seedFile(account.suffix, indexPath, "[]")
        hostB.removeFileDirect(account.suffix, convoPath)
        assertIs<SyncOutcome.Synced>(engineB.syncNow(SyncTrigger.MANUAL_SYNC))

        // A syncs while sessions are disabled: rev advances, baseline records sessionsSkipped and keeps old session hash
        val whileDisabled = assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(2L, whileDisabled.rev)
        assertFalse(whileDisabled.uploaded)
        val destKey = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        assertTrue(baseA.load(destKey)!!.sessionsSkipped)
        assertEquals(convoJson, hostA.file(account.suffix, convoPath))

        // Re-enable session sync on A without local edits: must merge and apply remote deletion
        optionsA = options.copy(syncSessions = true)
        val afterReenable = assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))
        assertFalse(afterReenable.uploaded)
        assertFalse(baseA.load(destKey)!!.sessionsSkipped)
        assertEquals(null, hostA.file(account.suffix, convoPath))
        assertEquals("[]", hostA.file(account.suffix, indexPath))

        assertIs<SyncOutcome.UpToDate>(engineA.syncNow(SyncTrigger.AUTO_APP_START))
    }

    @Test
    fun `共享快照路径包含 sharedSha，同 deviceId 不互相覆盖且拒绝替换不同内容`() = runTest {
        val transport = FakeSyncTransport()
        val webA = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        }
        val webB = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"))))
        }
        val engineA = engineFor(transport, webA, DeviceFormFactor.DESKTOP_WEB, "web-browser")
        val engineB = engineFor(transport, webB, DeviceFormFactor.DESKTOP_WEB, "web-browser")

        assertIs<SyncOutcome.Synced>(engineA.syncNow(SyncTrigger.MANUAL_SYNC))
        val stateA = SyncLegacyMigration.decodeState(transport.objects.getValue(SyncPaths.STATE_FILE).bytes)!!
        val snapABytes = transport.objects.getValue(stateA.sharedPath).bytes.copyOf()
        assertEquals(SyncPaths.sharedSnapshotPath(1L, "webbrows", stateA.sharedSha256), stateA.sharedPath)

        // Simulate B having read empty head before A committed, then pushing different bytes at the same rev
        val mergeB = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(
                base = null,
                local = SyncBundleBuilder.buildLocalBundle(webB, options),
                remote = SyncBundle(),
                config = MergeConfig(DeviceFormFactor.DESKTOP_WEB),
            ),
        )
        val pushedB = SyncRemoteOps.pushState(
            transport = transport,
            config = config,
            head = RemoteHead(state = null, etag = null, legacyBytes = null, migratedLegacy = false),
            ok = mergeB,
            options = options,
            nextRev = 1L,
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = "web-browser",
            deviceShort = SyncValueCodec.sanitizeDeviceShort("web-browser"),
            provider = webB,
            zipCodec = fakeZip,
            ts = 2_000L,
            onFail = { msg, err -> SyncOutcome.Failed(msg, cause = err) },
        )
        assertIs<PushResult.Conflict>(pushedB)
        assertTrue(transport.objects.getValue(stateA.sharedPath).bytes.contentEquals(snapABytes))
        val sharedPaths = transport.objects.keys.filter { it.startsWith("shared/snapshot-1-webbrows-") }
        assertEquals(2, sharedPaths.size)

        // Reader fails if committed shared snapshot bytes do not match sharedSha256
        val corrupted = "tampered".encodeToByteArray()
        transport.putDirect(stateA.sharedPath, corrupted)
        assertIs<SyncOutcome.Failed>(engineB.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(engineB.downloadForPreview().isFailure)

        // pushState refuses to replace an existing snapshot path with different content
        transport.objects.remove(SyncPaths.STATE_FILE)
        val collisionPath = SyncPaths.sharedSnapshotPath(
            1L,
            "webbrows",
            com.xjtu.toolbox.util.Sha256.hex(
                fakeZip.encode(
                    SyncLegacyMigration.encodeSharedSnapshotEntries(
                        mergeB.mergedAccounts, webB.createdBy, webB.appVersion,
                        mergeB.mergedSharedStores, mergeB.mergedSharedFiles, 3_000L,
                    ),
                ),
            ),
        )
        transport.putDirect(collisionPath, corrupted)
        val collidePush = SyncRemoteOps.pushState(
            transport = transport,
            config = config,
            head = RemoteHead(state = null, etag = null, legacyBytes = null, migratedLegacy = false),
            ok = mergeB,
            options = options,
            nextRev = 1L,
            formFactor = DeviceFormFactor.DESKTOP_WEB,
            deviceId = "web-browser",
            deviceShort = SyncValueCodec.sanitizeDeviceShort("web-browser"),
            provider = webB,
            zipCodec = fakeZip,
            ts = 3_000L,
            onFail = { msg, err -> SyncOutcome.Failed(msg, cause = err) },
        )
        assertIs<PushResult.Error>(collidePush)
        assertTrue(transport.objects.getValue(collisionPath).bytes.contentEquals(corrupted))
    }

    @Test
    fun `失败重试保留原始 pending 回滚记录且不被 MAX_ENTRIES 挤出`() = runTest {
        val transport = FakeSyncTransport()
        val shelfRel = com.xjtu.toolbox.archive.ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val shelfJson = """[{"ssno":"1001","title":"高数"}]"""
        val remoteHost = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")), mapOf("dark_mode" to 2_000L)))
            seedFile("", shelfRel, shelfJson)
        }
        assertIs<SyncOutcome.Synced>(engineFor(transport, remoteHost, DeviceFormFactor.MOBILE_COMPACT, "rem-rb").syncNow(SyncTrigger.MANUAL_SYNC))

        var failRowWrite = true
        val localHost = FakeHost(
            accountList = listOf(account),
            failRowApply = { failRowWrite },
        ).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")), mapOf("dark_mode" to 1_000L)))
        }
        val rollbackStorage = MemoryRollbackStorage()
        val rollbackStore = SyncRollbackStore(rollbackStorage)
        val localEngine = engineFor(transport, localHost, DeviceFormFactor.MOBILE_COMPACT, "loc-rb", rollbackStorage = rollbackStorage)

        // 4 consecutive failed retries: attempt 1 updates dark_mode then fails on row; retries 2..4 only see row mutation
        repeat(4) {
            assertIs<SyncOutcome.Failed>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        }
        assertEquals(StoreValue.S("dark"), localHost.store("app_settings")?.keys?.get("dark_mode"))
        assertTrue(rollbackStore.peekLatest()!!.pending)

        // Pending recovery entry must not evict completed entries, and completed entries must not evict it
        repeat(3) { i ->
            rollbackStore.record(RollbackEntry(id = "other-$i", createdAtMs = i.toLong(), rev = 0L, pending = false))
        }
        val storedEntries = AppJson.decodeFromString<List<RollbackEntry>>(rollbackStorage.loadAll()!!)
        assertEquals(4, storedEntries.size)
        assertTrue(storedEntries.any { it.pending && it.keys.any { k -> k.key == "dark_mode" } })

        // Pending 记录不占已完成历史名额：3 条已完成记录全部保留，先撤销它们，再撤销 pending
        repeat(3) { rollbackStore.popLatest(localHost.importTarget()).getOrThrow() }
        localEngine.undoLastAutoSync().getOrThrow()
        assertEquals(StoreValue.S("light"), localHost.store("app_settings")?.keys?.get("dark_mode"))
        assertEquals(null, localHost.file("", shelfRel))

        // Retry once more failing, then succeed -> pending cleared to false
        assertIs<SyncOutcome.Failed>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(rollbackStore.peekLatest()!!.pending)
        failRowWrite = false
        assertIs<SyncOutcome.Synced>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertFalse(rollbackStore.peekLatest()!!.pending)
        localEngine.undoLastAutoSync().getOrThrow()
        assertEquals(StoreValue.S("light"), localHost.store("app_settings")?.keys?.get("dark_mode"))
        assertEquals(null, localHost.file("", shelfRel))
    }

    private val coursePath = ArchiveRowFamilies.CUSTOM_COURSES_REL
    private val appointment = """{"id":7,"accountId":"2210000001","termCode":"2025-2026-2","courseName":"预约","dayOfWeek":1,"startSection":1,"endSection":1,"weekBits":"1","createdAt":5,"startMinuteOfDay":480,"endMinuteOfDay":490}"""
    private val sectionKey = listOf(account.accountId, "2025-2026-2", "预约", "1", "1", "1", "1", "5").joinToString("\u0001")

    // 旧端按 Int 解码，不检查版本值，解不开就会在读取 state.json 时停止。
    @kotlinx.serialization.Serializable
    private data class LegacyStateHeader(val schemaVersion: Int = 1)

    @Test
    fun `两端各一条分钟预约合并后阻止旧端读写 只剩一条也不降级`() = runTest {
        val transport = FakeSyncTransport()
        val second = appointment.replace("480", "495").replace("490", "505")
        val phone = FakeHost(listOf(account)).apply { seedFile("", coursePath, "[$appointment]") }
        val tablet = FakeHost(listOf(account)).apply { seedFile("", coursePath, "[$second]") }
        val phoneSync = engineFor(transport, phone, DeviceFormFactor.MOBILE_COMPACT, "phone")
        val tabletSync = engineFor(transport, tablet, DeviceFormFactor.TABLET_WIDE, "tablet")
        fun state() = transport.objects.getValue(SyncPaths.STATE_FILE).bytes
        fun legacyVersion() = runCatching { AppJson.decodeFromString<LegacyStateHeader>(state().decodeToString()) }.getOrNull()
        assertIs<SyncOutcome.Synced>(phoneSync.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(1, legacyVersion()?.schemaVersion)
        val old = state()
        transport.stateConflictBudget = 1
        assertIs<SyncOutcome.Synced>(tabletSync.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(null, legacyVersion())
        assertEquals(2, SyncLegacyMigration.decodeState(state())?.schemaVersion)
        val preview = fakeZip.decode(phoneSync.downloadForPreview().getOrThrow())
        assertEquals(2, assertIs<ArchiveInspection.Ok>(StoreArchive.inspect(archiveSourceOfBytes(preview))).manifest.version)
        assertIs<SyncOutcome.Synced>(phoneSync.syncNow(SyncTrigger.MANUAL_SYNC))
        val both = checkNotNull(phone.file("", coursePath))
        assertTrue("480" in both && "495" in both)
        assertIs<SyncOutcome.UpToDate>(phoneSync.syncNow(SyncTrigger.MANUAL_SYNC))

        tablet.seedFile("", coursePath, "[$appointment]")
        assertIs<SyncOutcome.Synced>(tabletSync.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(2, SyncLegacyMigration.decodeState(state())?.schemaVersion)
        assertEquals(null, legacyVersion())

        // 模拟远端被旧快照还原。不能把缺行当成主动删除，也不能发布新的合并结果。
        transport.putDirect(SyncPaths.STATE_FILE, old)
        transport.putPaths.clear()
        transport.getPaths.clear()
        val failure = assertIs<SyncOutcome.Failed>(phoneSync.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue("版本已回退" in failure.message)
        assertEquals(listOf(SyncPaths.STATE_FILE), transport.getPaths)
        assertTrue(transport.putPaths.isEmpty())
        assertEquals(both, phone.file("", coursePath))
    }

    @Test
    fun `旧版同步目录兼容缺省版本 拒绝无法识别的版本`() {
        fun read(version: String) = SyncLegacyMigration.decodeState("""{"schemaVersion":$version}""".encodeToByteArray())
        assertEquals(1, SyncLegacyMigration.decodeState("{}".encodeToByteArray())?.schemaVersion)
        assertEquals(1, read("1")?.schemaVersion)
        assertEquals(2, read("""{"major":2}""")?.schemaVersion)
        assertEquals(null, read("2"))
        assertEquals(null, read("""{"major":3}"""))
    }

    private fun legacyRowHashes(): Map<String, String> {
        val row = ArchiveFile("", coursePath, "[$appointment]")
        val hash = SyncRowMerger.hashLocalRows(listOf(row)).values.single()
        return mapOf(SyncValueCodec.entryKey(coursePath, sectionKey) to hash)
    }

    @Test
    fun `旧节次基线只匹配哈希相同的分钟预约且双向删除均生效`() {
        fun files(rows: String) = listOf(ArchiveFile("", coursePath, "[$rows]"))
        val base = legacyRowHashes()
        val first = files(appointment)
        // 自增 id 是本机的，不影响旧哈希匹配。
        val otherId = files(appointment.replace("\"id\":7", "\"id\":9"))
        val localDeleted = SyncRowMerger.merge(base, emptyList(), otherId)
        assertTrue(localDeleted.remoteChanged)
        assertTrue(localDeleted.localMutations.isEmpty())
        assertTrue(localDeleted.mergedFiles.isEmpty())
        assertTrue(localDeleted.rowHashes.isEmpty())

        val remoteDeleted = SyncRowMerger.merge(base, first, emptyList())
        assertFalse(remoteDeleted.remoteChanged)
        val businessKey = listOf(sectionKey, "480", "490").joinToString("\u0001")
        assertEquals(setOf(businessKey), remoteDeleted.localMutations.single().removeBusinessKeys)
        assertTrue(remoteDeleted.rowHashes.isEmpty())

        val second = appointment.replace("480", "495").replace("490", "505")
        val retained = SyncRowMerger.merge(base, emptyList(), files("$appointment,$second"))
        assertEquals(SyncRowMerger.hashLocalRows(files(second)), retained.rowHashes)
        assertEquals("495", retained.localMutations.single().add.single()["startMinuteOfDay"].toString())
        assertTrue(retained.remoteChanged)
        val upgraded = SyncRowMerger.merge(base, first, otherId)
        assertEquals(SyncRowMerger.hashLocalRows(first), upgraded.rowHashes)
        assertFalse(upgraded.remoteChanged)
        assertTrue(upgraded.localMutations.isEmpty())

        val edited = files(appointment.dropLast(1) + ""","location":"新教室"}""")
        val remoteEdit = SyncRowMerger.merge(base, first, edited)
        assertEquals(SyncRowMerger.hashLocalRows(edited), remoteEdit.rowHashes)
        assertEquals(1, remoteEdit.localMutations.single().replace.size)
        assertEquals(SyncRowMerger.hashLocalRows(edited), SyncRowMerger.merge(base, emptyList(), edited).rowHashes)
    }

    @Test
    fun `升级后上传并发变动触发重试仍可应用远端对旧基线预约的删除`() = runTest {
        val transport = FakeSyncTransport()
        val remote = FakeHost(listOf(account)).apply { seedFile("", coursePath, "[$appointment]") }
        val local = FakeHost(listOf(account))
        val baseline = MemoryBaselineStorage()
        val otherEngine = engineFor(transport, remote, DeviceFormFactor.TABLET_WIDE, "other-calendar")
        val engine = engineFor(transport, local, DeviceFormFactor.MOBILE_COMPACT, "local-calendar", baseline)
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        val key = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        baseline.save(key, checkNotNull(baseline.load(key)).copy(rowHashes = legacyRowHashes()))
        assertTrue(local.file("", coursePath) != null)
        remote.removeFileDirect("", coursePath)
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))

        local.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        transport.onAfterStatePut = {
            transport.onAfterStatePut = null
            local.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"))))
        }
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(transport.onAfterStatePut == null)
        assertEquals(1, local.rowDeleteCalls)
        assertEquals(null, local.file("", coursePath))
        assertTrue(checkNotNull(baseline.load(key)).rowHashes.isEmpty())
        assertIs<SyncOutcome.UpToDate>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
    }

    @Test
    fun `上传提交后本地删除不会在重试中被误判为远端新增复活，未落盘远端键仍会写入本地`() = runTest {
        val transport = FakeSyncTransport()
        val other = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
        }
        val local = FakeHost(listOf(account))
        val otherEngine = engineFor(transport, other, DeviceFormFactor.TABLET_WIDE, "oth-rc")
        val baselineLocal = MemoryBaselineStorage()
        val localEngine = engineFor(transport, local, DeviceFormFactor.MOBILE_COMPACT, "loc-rc", baselineLocal)

        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertIs<SyncOutcome.Synced>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        val destKey = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        assertEquals(1L, baselineLocal.load(destKey)!!.rev)

        // Remote adds unrelated key remote_only; local adds skin_id = mint
        other.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"), "hero_motion" to StoreValue.S("off"))))
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        local.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"), "skin_id" to StoreValue.S("mint"))))

        // Right after state.json commits on upload, user deletes skin_id locally
        var deletedDuringUpload = false
        transport.onAfterStatePut = {
            if (!deletedDuringUpload) {
                deletedDuringUpload = true
                local.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
            }
        }
        val synced = assertIs<SyncOutcome.Synced>(localEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(deletedDuringUpload)
        assertEquals(4L, synced.rev)
        // skin_id must remain deleted both locally and on remote
        assertEquals(null, local.store("app_settings")?.keys?.get("skin_id"))
        // unapplied remote key hero_motion must still be applied locally
        assertEquals(StoreValue.S("off"), local.store("app_settings")?.keys?.get("hero_motion"))
        assertEquals(4L, baselineLocal.load(destKey)!!.rev)

        // Verify remote agrees
        assertIs<SyncOutcome.Synced>(otherEngine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(null, other.store("app_settings")?.keys?.get("skin_id"))
        assertEquals(StoreValue.S("off"), other.store("app_settings")?.keys?.get("hero_motion"))
    }

    @Test
    fun `上传提交后重试失败时不推进持久化基线`() = runTest {
        val transport = FakeSyncTransport()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
        }
        val baseline = MemoryBaselineStorage()
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "loc-nf", baseline)
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        val destKey = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        assertEquals(1L, baseline.load(destKey)!!.rev)

        host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"), "skin_id" to StoreValue.S("mint"))))
        transport.onAfterStatePut = {
            transport.onAfterStatePut = null
            host.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("system"))))
            transport.failNextWith = IllegalStateException("network dropped on retry")
        }
        assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertEquals(1L, baseline.load(destKey)!!.rev)
    }

    @Test
    fun `发布过程中切号即使快照相同也不应用或保存新基线`() = runTest {
        val transport = FakeSyncTransport()
        val baseline = MemoryBaselineStorage()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
            partitionOf = { if (SyncPaths.STATE_FILE in transport.objects) "accB" else "accA" }
        }
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "mobile-001", baselineStorage = baseline)

        assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(SyncPaths.STATE_FILE in transport.objects)
        val destKey = "${config.serverUrl.trimEnd('/')}|${config.remoteDir.trim('/')}|${config.username}"
        assertTrue(baseline.load(destKey) == null)
    }

    @Test
    fun `发布前账号分区与同步开始时不一致则中止，不发布不应用且丢弃日志`() = runTest {
        val transport = FakeSyncTransport()
        val rollback = MemoryRollbackStorage()
        val host = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
            var calls = 0
            partitionOf = { if (calls++ == 0) "accA" else "accB" }
        }
        val engine = engineFor(transport, host, DeviceFormFactor.MOBILE_COMPACT, "mobile-001", rollbackStorage = rollback)

        assertIs<SyncOutcome.Failed>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
        assertTrue(!transport.objects.containsKey(SyncPaths.STATE_FILE))
        assertTrue(!engine.canUndoLastSync())

        // partition 为 null 的端不校验
        host.partitionOf = { null }
        assertIs<SyncOutcome.Synced>(engine.syncNow(SyncTrigger.MANUAL_SYNC))
    }

    @Test
    fun `删账号后本机空了，清掉基线再同步，云端内容留着并回到本机`() = runTest {
        val transport = FakeSyncTransport()
        val before = FakeHost(listOf(account)).apply {
            seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))))
        }
        val stale = MemoryBaselineStorage()
        assertIs<SyncOutcome.Synced>(
            engineFor(transport, before, DeviceFormFactor.MOBILE_COMPACT, "phone-01", baselineStorage = stale).syncNow(SyncTrigger.MANUAL_SYNC),
        )

        val again = FakeHost(listOf(account))
        engineFor(transport, again, DeviceFormFactor.MOBILE_COMPACT, "phone-01", baselineStorage = MemoryBaselineStorage())
            .syncNow(SyncTrigger.MANUAL_SYNC)
        assertEquals(StoreValue.S("dark"), again.store("app_settings")?.keys?.get("dark_mode"))

        // 对照：基线还在时，同样的空本机会被当成「用户删了」，所以删账号必须清它
        val lost = FakeHost(listOf(account))
        engineFor(transport, lost, DeviceFormFactor.MOBILE_COMPACT, "phone-01", baselineStorage = stale)
            .syncNow(SyncTrigger.MANUAL_SYNC)
        assertEquals(null, lost.store("app_settings")?.keys?.get("dark_mode"))
    }

    private fun engineFor(
        transport: SyncTransport,
        host: FakeHost,
        formFactor: DeviceFormFactor,
        deviceId: String,
        baselineStorage: SyncBaselineStorage = MemoryBaselineStorage(),
        rollbackStorage: SyncRollbackStorage = MemoryRollbackStorage(),
        loadOptions: () -> SyncOptions = { options },
    ): UnifiedSyncEngine {
        var now = 1_760_000_000_000L
        return UnifiedSyncEngine(
            formFactor = formFactor,
            deviceId = deviceId,
            transport = transport,
            loadConfig = { config },
            loadOptions = loadOptions,
            provider = host,
            zipCodec = fakeZip,
            baselineStorage = baselineStorage,
            rollbackStorage = rollbackStorage,
            nowMs = { now++ },
        )
    }

    private class MemoryBaselineStorage : SyncBaselineStorage {
        private val data = mutableMapOf<String, SyncBaseline>()
        override fun load(destinationKey: String): SyncBaseline? = data[destinationKey]
        override fun save(destinationKey: String, baseline: SyncBaseline) { data[destinationKey] = baseline }
        override fun clear(destinationKey: String) { data.remove(destinationKey) }
    }

    private class MemoryRollbackStorage : SyncRollbackStorage {
        private var raw: String? = null
        override fun loadAll(): String? = raw
        override fun saveAll(json: String) { raw = json }
    }

    private class JsonZipCodec : SyncZipCodec {
        override fun encode(entries: Map<String, ByteArray>): ByteArray =
            AppJson.encodeToString(entries.mapValues { Base64.Default.encode(it.value) }).encodeToByteArray()

        override suspend fun decode(bytes: ByteArray): Map<String, ByteArray> =
            AppJson.decodeFromString<Map<String, String>>(bytes.decodeToString())
                .mapValues { Base64.Default.decode(it.value) }
    }

    private class FakeSyncTransport : SyncTransport {
        data class Obj(val bytes: ByteArray, val etag: String)
        val objects = linkedMapOf<String, Obj>()
        val getPaths = mutableListOf<String>()
        val putPaths = mutableListOf<String>()
        var etagCounter = 1
        var stateConflictBudget = 0
        var statePutAttempts = 0
        var failNextWith: Throwable? = null
        var omitEtagOnGet = false
        var onGetShared: (() -> Unit)? = null
        var onBeforeStatePut: (() -> Unit)? = null
        var onAfterStatePut: (() -> Unit)? = null

        fun putDirect(path: String, bytes: ByteArray) {
            objects[path] = Obj(bytes.copyOf(), "\"e${etagCounter++}\"")
        }

        override suspend fun getObject(config: WebDavConfig, relativePath: String, maxBytes: Long): Result<WebDavObjectResult> {
            failNextWith?.let { err -> failNextWith = null; return Result.failure(err) }
            getPaths += relativePath
            val obj = objects[relativePath] ?: return Result.failure(WebDavNotFoundException("404: $relativePath"))
            if (relativePath.startsWith("shared/")) onGetShared?.invoke()
            return Result.success(WebDavObjectResult(obj.bytes.copyOf(), if (omitEtagOnGet && relativePath == SyncPaths.STATE_FILE) null else obj.etag))
        }

        override suspend fun headObject(config: WebDavConfig, relativePath: String): Result<RemoteBackupMeta> {
            val obj = objects[relativePath] ?: return Result.success(RemoteBackupMeta(exists = false, fileName = relativePath))
            return Result.success(RemoteBackupMeta(exists = true, fileName = relativePath, sizeBytes = obj.bytes.size.toLong(), etag = obj.etag))
        }

        override suspend fun putObject(
            config: WebDavConfig, relativePath: String, bytes: ByteArray, contentType: ContentType,
            ifMatch: String?, ifNoneMatch: String?, maxBytes: Long,
        ): Result<RemoteBackupMeta> {
            if (relativePath == SyncPaths.STATE_FILE) {
                onBeforeStatePut?.invoke()
                statePutAttempts++
                if (stateConflictBudget > 0) {
                    stateConflictBudget--
                    return Result.failure(WebDavPreconditionFailedException("412 simulated"))
                }
            }
            val existing = objects[relativePath]
            if (ifMatch != null && existing?.etag != ifMatch) return Result.failure(WebDavPreconditionFailedException("412 etag mismatch"))
            if (ifNoneMatch == "*" && existing != null) return Result.failure(WebDavPreconditionFailedException("412 already exists"))
            val etag = "\"e${etagCounter++}\""
            objects[relativePath] = Obj(bytes.copyOf(), etag)
            putPaths += relativePath
            if (relativePath == SyncPaths.STATE_FILE) onAfterStatePut?.invoke()
            return Result.success(RemoteBackupMeta(exists = true, fileName = relativePath, sizeBytes = bytes.size.toLong(), etag = etag))
        }

        override suspend fun deleteObject(config: WebDavConfig, relativePath: String): Result<Boolean> =
            Result.success(objects.remove(relativePath) != null)
    }

    private class FakeHost(
        private val accountList: List<ArchiveAccount>,
        private val rejectRemoveKey: Boolean = false,
        private val forbidRawRowPutFile: Boolean = false,
        private val failRowApply: () -> Boolean = { false },
        private val fileRelPathHook: (String, String?, String) -> String? = { _, _, relPath -> relPath },
        private val fileContentHook: (String, String?, String, String) -> String? = { _, _, _, content -> content },
    ) : SyncSnapshotProvider {
        private val stores = linkedMapOf<String, StoreSnapshot>()
        private val files = linkedMapOf<Pair<String, String>, String>()
        private val binaries = linkedMapOf<Pair<String, String>, ByteArray>()
        var rowApplyCalls = 0
        var rowDeleteCalls = 0
        var partitionOf: () -> String? = { null }

        override val createdBy = "test"
        override val appVersion = "1.0"
        override fun accounts(): List<ArchiveAccount> = accountList
        override fun readStores(): List<StoreSnapshot> = stores.values.toList()
        override fun readFiles(): List<ArchiveFile> = files.map { (k, v) -> ArchiveFile(k.first, k.second, v) }
        override fun readBinaryFiles(): List<ArchiveBinaryFile> = binaries.map { (k, v) -> ArchiveBinaryFile(k.first, k.second, v.copyOf()) }
        override fun importTarget(): ArchiveImportTarget = target

        fun seed(snapshot: StoreSnapshot) { stores[snapshot.rawName] = snapshot }
        fun removeStoreDirect(rawName: String) { stores.remove(rawName) }
        fun seedFile(suffix: String, relPath: String, content: String) { files[suffix to relPath] = content }
        fun removeFileDirect(suffix: String, relPath: String) { files.remove(suffix to relPath) }
        fun seedBinary(suffix: String, relPath: String, bytes: ByteArray) { binaries[suffix to relPath] = bytes.copyOf() }
        fun store(rawName: String): StoreSnapshot? = stores[rawName]
        fun file(suffix: String, relPath: String): String? = files[suffix to relPath]

        private val target = object : ArchiveImportTarget {
            override fun rowAccountPartition(): String? = partitionOf()
            override fun readStore(rawName: String): StoreSnapshot? = stores[rawName]
            override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
                val old = stores[rawName]
                val k = linkedMapOf<String, StoreValue>().apply { old?.keys?.let(::putAll); put(key, value) }
                val a = linkedMapOf<String, Long>().apply { old?.writtenAt?.let(::putAll); if (at != null) put(key, at) }
                stores[rawName] = StoreSnapshot(rawName, k, a)
            }
            override fun removeKey(rawName: String, key: String): Boolean {
                if (rejectRemoveKey) return false
                val old = stores[rawName] ?: return false
                if (key !in old.keys) return false
                stores[rawName] = StoreSnapshot(rawName, old.keys - key, old.writtenAt - key)
                return true
            }
            override fun readFile(suffix: String, relPath: String): String? = files[suffix to relPath]
            override fun putFile(suffix: String, relPath: String, content: String) {
                if (forbidRawRowPutFile && com.xjtu.toolbox.archive.ArchiveRowFamilies.of(relPath) != null) {
                    error("Row family must not use putFile: $relPath")
                }
                files[suffix to relPath] = content
            }
            override fun applyRowFile(suffix: String, relPath: String, content: String): Boolean {
                if (failRowApply()) return false
                rowApplyCalls++
                files[suffix to relPath] = content
                return true
            }
            override fun deleteRowFile(suffix: String, relPath: String): Boolean {
                if (failRowApply()) return false
                rowDeleteCalls++
                return files.remove(suffix to relPath) != null
            }
            override fun fileRelPath(suffix: String, accountId: String?, relPath: String): String? =
                fileRelPathHook(suffix, accountId, relPath)
            override fun fileContent(suffix: String, accountId: String?, relPath: String, content: String): String? =
                fileContentHook(suffix, accountId, relPath, content)
            override fun readBinaryFile(suffix: String, relPath: String): ByteArray? = binaries[suffix to relPath]?.copyOf()
            override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) { binaries[suffix to relPath] = bytes.copyOf() }
            override fun removeFile(suffix: String, relPath: String): Boolean =
                files.remove(suffix to relPath) != null || binaries.remove(suffix to relPath) != null
        }
    }
}
