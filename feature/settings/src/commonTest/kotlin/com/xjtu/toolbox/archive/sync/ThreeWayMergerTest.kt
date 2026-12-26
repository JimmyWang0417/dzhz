package com.xjtu.toolbox.archive.sync

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveCodec
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchivePaths
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThreeWayMergerTest {

    private val accountA = ArchiveAccount("2210000001", "_2210000001", "UNDERGRADUATE", 1_000L)
    private val accountB = ArchiveAccount("2210000002", "_2210000002", "UNDERGRADUATE", 1_000L)
    private val defaultConfig = MergeConfig(DeviceFormFactor.MOBILE_COMPACT)

    @Test
    fun `督学名单从旧网页快照恢复为集合，相同的本机名单不会重复同步`() {
        val base = "pidai_study"
        val path = ArchivePaths.storePath(base, "")
        val packages = listOf("org.example.one", "org.example.two")
        val web = StoreSnapshot(base, mapOf("targets" to StoreValue.S(packages.joinToString(","))))
        val legacy = ArchiveCodec.encodeStore(web, base, "").encodeToByteArray()
        val remote = SyncLegacyMigration.bundleFromArchiveEntries(
            mapOf(path to legacy), null, null, emptyMap(), syncMedia = false,
        )
        val first = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(null, SyncBundle(), remote, defaultConfig))
        val targets = StoreValue.SetValue(packages)
        assertEquals(targets, first.localKeyMutations.single().value)

        val webStores = SyncBundleBuilder.normalizeStores(
            listOf(web), emptyList(), false, mutableMapOf(), mutableMapOf(),
        )
        val android = SyncBundle(stores = listOf(StoreSnapshot(base, mapOf("targets" to targets))))
        val next = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(first.nextBaseline, SyncBundle(stores = webStores), android, defaultConfig),
        )
        assertFalse(next.localChanged)
        assertFalse(next.remoteChanged)
    }

    private fun baselineOf(
        local: SyncBundle,
        syncMedia: Boolean = true,
        syncProfile: Boolean = true,
    ): SyncBaseline {
        val ok = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(null, local, SyncBundle(accounts = local.accounts, accountIds = local.accountIds),
                MergeConfig(DeviceFormFactor.MOBILE_COMPACT, syncMedia = syncMedia, syncProfile = syncProfile)),
        )
        return ok.nextBaseline
    }

    @Test
    fun `本地未变且远端新增或修改时，即使缺 at 也采纳远端`() {
        val baseBundle = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")))),
        )
        val base = baselineOf(baseBundle)
        val remote = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("dark"),
                        "skin_id" to StoreValue.S("mint"),
                    ),
                ),
            ),
        )
        val result = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, baseBundle, remote, defaultConfig))
        assertEquals(StoreValue.S("dark"), result.localKeyMutations.first { it.key == "dark_mode" }.value)
        assertEquals(StoreValue.S("mint"), result.localKeyMutations.first { it.key == "skin_id" }.value)
        assertFalse(result.remoteChanged)
    }

    @Test
    fun `删除墓碑双向生效且不复活`() {
        val v1 = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("light"),
                        "skin_id" to StoreValue.S("ocean"),
                        "hero_motion" to StoreValue.S("auto"),
                    ),
                ),
            ),
        )
        val base = baselineOf(v1)
        val local = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("light"),
                        "hero_motion" to StoreValue.S("auto"),
                    ),
                ),
            ),
        )
        val remote = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("light"),
                        "skin_id" to StoreValue.S("ocean"),
                    ),
                ),
            ),
        )
        val result = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, local, remote, defaultConfig))
        val mergedApp = result.mergedSharedStores.first { it.rawName == "app_settings" }
        assertEquals(setOf("dark_mode"), mergedApp.keys.keys)
        assertNull(result.localKeyMutations.first { it.key == "hero_motion" }.value)
        assertTrue(result.remoteChanged)
    }

    @Test
    fun `双方并发修改同一键时按 at LWW，平局或缺 at 时本地胜`() {
        val baseBundle = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("system"),
                        "skin_id" to StoreValue.S("base"),
                        "hero_motion" to StoreValue.S("auto"),
                    ),
                ),
            ),
        )
        val base = baselineOf(baseBundle)
        val local = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("light"),
                        "skin_id" to StoreValue.S("local-tie"),
                        "hero_motion" to StoreValue.S("local-no-at"),
                    ),
                    writtenAt = mapOf("dark_mode" to 100L, "skin_id" to 200L),
                ),
            ),
        )
        val remote = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf(
                        "dark_mode" to StoreValue.S("dark"),
                        "skin_id" to StoreValue.S("remote-tie"),
                        "hero_motion" to StoreValue.S("remote-no-at"),
                    ),
                    writtenAt = mapOf("dark_mode" to 200L, "skin_id" to 200L),
                ),
            ),
        )
        val result = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, local, remote, defaultConfig))
        val merged = result.mergedSharedStores.first { it.rawName == "app_settings" }.keys
        assertEquals(StoreValue.S("dark"), merged["dark_mode"])
        assertEquals(StoreValue.S("local-tie"), merged["skin_id"])
        assertEquals(StoreValue.S("local-no-at"), merged["hero_motion"])
    }

    @Test
    fun `红线与凭据、设备本地、可重建店不被合并或删除`() {
        val local = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(
                StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S("pw"))),
                StoreSnapshot("cookies_normal_2210000001", mapOf("c" to StoreValue.S("v"))),
                StoreSnapshot("home_usage", mapOf("count" to StoreValue.I(5))),
                StoreSnapshot("schedule_cache_2210000001", mapOf("term" to StoreValue.S("2026"))),
                StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"), "dynamic_color" to StoreValue.B(true))),
            ),
        )
        val result = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(null, local, SyncBundle(accounts = listOf(accountA)), defaultConfig))
        assertEquals(listOf("app_settings"), result.mergedSharedStores.map { it.rawName })
        assertEquals(setOf("dark_mode"), result.mergedSharedStores.first().keys.keys)
        assertTrue(result.localKeyMutations.isEmpty())
    }

    /** 旧版还在同步这几份计数：从远端拿掉，没升级的设备会当成被删，把自己那份也清掉。 */
    @Test
    fun `旧版同步上来的手账计数原样留在远端，不写进本机`() {
        val counts = StoreSnapshot("game_playtime", mapOf("counts" to StoreValue.S("旧")), mapOf("counts" to 100L))
        val settings = StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))
        val local = SyncBundle(accounts = listOf(accountA), stores = listOf(settings, counts.copy(keys = mapOf("counts" to StoreValue.S("新")))))
        for (syncMedia in listOf(true, false)) {
            val ok = assertIs<MergeOutcome.Ok>(
                ThreeWayMerger.merge(null, local, SyncBundle(accounts = listOf(accountA), stores = listOf(counts)), defaultConfig.copy(syncMedia = syncMedia)),
            )
            assertEquals(counts, ok.mergedSharedStores.first { it.rawName == "game_playtime" })
            assertTrue(ok.localKeyMutations.isEmpty())
        }
    }

    @Test
    fun `Profile 槽位与共享快照隔离，不混入 sharedStores`() {
        val local = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))),
            profileKeys = mapOf("home_layout" to (StoreValue.S("cards") to 100L)),
        )
        val remote = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))),
            profileKeys = mapOf("bottom_bar_tabs" to (StoreValue.S("schedule,mine") to 200L)),
        )
        val result = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(null, local, remote, defaultConfig))
        assertEquals(setOf("dark_mode"), result.mergedSharedStores.first().keys.keys)
        assertEquals(setOf("home_layout", "bottom_bar_tabs"), result.mergedProfile.keys)
    }

    @Test
    fun `超过 30% 删除与账号集合不匹配时触发 NeedsConfirmation`() {
        val keys10 = (1..10).associate { "custom_color_k$it" to StoreValue.S("v$it") }
        val baseBundle = SyncBundle(accounts = listOf(accountA), stores = listOf(StoreSnapshot("app_settings", keys10)))
        val base = baselineOf(baseBundle)
        val remoteDropped4 = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(StoreSnapshot("app_settings", keys10.filterKeys { !it.endsWith("1") && !it.endsWith("2") && !it.endsWith("3") && !it.endsWith("4") })),
        )
        val massDelete = ThreeWayMerger.merge(base, baseBundle, remoteDropped4, defaultConfig)
        val confirm = assertIs<MergeOutcome.NeedsConfirmation>(massDelete)
        assertEquals(4, confirm.deletedKeysCount)
        assertEquals(10, confirm.localTotalKeys)

        val forced = ThreeWayMerger.merge(base, baseBundle, remoteDropped4, defaultConfig.copy(force = true))
        assertIs<MergeOutcome.Ok>(forced)

        val mismatch = ThreeWayMerger.merge(
            base = null,
            local = SyncBundle(accounts = listOf(accountA)),
            remote = SyncBundle(accounts = listOf(accountB)),
            config = defaultConfig,
        )
        assertIs<MergeOutcome.NeedsConfirmation>(mismatch)
    }

    @Test
    fun `agent_sessions 按会话文件合并并重建索引，不复活已删会话`() {
        val idxBase = """[{"id":"a","title":"A","createdAt":1,"updatedAt":10},{"id":"b","title":"B","createdAt":1,"updatedAt":20}]"""
        val baseBundle = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", idxBase),
                ArchiveFile("_2210000001", "agent_sessions/convo_a.json", """{"messages":["a1"]}"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_b.json", """{"messages":["b1"]}"""),
            ),
        )
        val base = baselineOf(baseBundle)
        val local = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", """[{"id":"b","title":"B","createdAt":1,"updatedAt":20}]"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_b.json", """{"messages":["b1"]}"""),
            ),
        )
        val remote = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", """[{"id":"c","title":"C","createdAt":3,"updatedAt":30},{"id":"a","title":"A","createdAt":1,"updatedAt":10},{"id":"b","title":"B","createdAt":1,"updatedAt":20}]"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_a.json", """{"messages":["a1"]}"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_b.json", """{"messages":["b1"]}"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_c.json", """{"messages":["c1"]}"""),
            ),
        )
        val ok = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, local, remote, defaultConfig))
        val paths = ok.mergedSharedFiles.map { it.relPath }.toSet()
        assertFalse("agent_sessions/convo_a.json" in paths)
        assertTrue("agent_sessions/convo_b.json" in paths)
        assertTrue("agent_sessions/convo_c.json" in paths)
        val idx = ok.mergedSharedFiles.first { it.relPath == "agent_sessions/index.json" }.content
        assertFalse(""""id":"a"""" in idx)
        assertTrue(""""id":"b"""" in idx)
        assertTrue(""""id":"c"""" in idx)
    }

    @Test
    fun `supportsBinaryFiles 为 false 时保留远端二进制引用且不产生删除`() {
        val ref = SyncBlobRef(SyncValueCodec.KIND_BINARY_FILE, "accounts/_2210000001/files/profile/custom_avatar.jpg", "sha-avatar", 42L, "image/jpeg")
        val refKey = SyncValueCodec.blobRefKey(ref.kind, ref.key)
        val fileKey = SyncValueCodec.fileKey("_2210000001", "profile/custom_avatar.jpg")
        val base = SyncBaseline(binaryHashes = mapOf(fileKey to "sha-avatar"), accountIds = listOf(accountA.accountId))
        val remote = SyncBundle(
            accounts = listOf(accountA),
            blobRefs = mapOf(refKey to ref),
        )
        val ok = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(
                base = base,
                local = SyncBundle(accounts = listOf(accountA)),
                remote = remote,
                config = defaultConfig.copy(supportsBinaryFiles = false),
            ),
        )
        assertEquals(ref, ok.mergedBlobs[refKey])
        assertTrue(ok.localBinaryMutations.isEmpty())
        assertFalse(ok.remoteChanged)
        assertEquals(mapOf(fileKey to "sha-avatar"), ok.nextBaseline.binaryHashes)
    }

    @Test
    fun `supportsRowFamily 为 false 时保留远端不支持的行族及基线哈希`() {
        val shelfRel = com.xjtu.toolbox.archive.ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val shelfJson = """[{"ssno":"1001","title":"高等数学"}]"""
        val hKey = SyncValueCodec.entryKey(shelfRel, "1001")
        val base = SyncBaseline(rowHashes = mapOf(hKey to "prev-hash"), accountIds = listOf(accountA.accountId))
        val remote = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(ArchiveFile("", shelfRel, shelfJson)),
        )
        val ok = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(
                base = base,
                local = SyncBundle(accounts = listOf(accountA)),
                remote = remote,
                config = defaultConfig.copy(supportsRowFamily = { it != shelfRel }),
            ),
        )
        assertEquals(shelfJson, ok.mergedSharedFiles.first { it.relPath == shelfRel }.content)
        assertTrue(ok.localRowMutations.isEmpty())
        assertFalse(ok.remoteChanged)
        assertEquals("prev-hash", ok.nextBaseline.rowHashes[hKey])
    }

    @Test
    fun `行族畸形 JSON、非数组和缺业务键抛异常，合法空数组正常合并`() {
        val shelfRel = com.xjtu.toolbox.archive.ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val local = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(ArchiveFile("", shelfRel, """[{"ssno":"1001","title":"线代"}]""")),
        )
        val base = baselineOf(local)
        for (bad in listOf("not-json", "{}", """[{}]""", """[123]""")) {
            val failed = runCatching {
                ThreeWayMerger.merge(
                    base = base,
                    local = local,
                    remote = SyncBundle(accounts = listOf(accountA), files = listOf(ArchiveFile("", shelfRel, bad))),
                    config = defaultConfig,
                )
            }
            assertTrue(failed.isFailure, "Expected failure for row payload: $bad")
        }
        val emptyOk = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(
                base = base,
                local = local,
                remote = SyncBundle(accounts = listOf(accountA), files = listOf(ArchiveFile("", shelfRel, "[]"))),
                config = defaultConfig,
            ),
        )
        assertEquals(setOf("1001"), emptyOk.localRowMutations.single().removeBusinessKeys)
    }

    @Test
    fun `空的 agent_sessions index_json 保留在基线，empty 字段按胜出正文重算`() {
        val emptyLocal = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(ArchiveFile("_2210000001", "agent_sessions/index.json", "[]")),
        )
        val emptyRes = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(null, emptyLocal, emptyLocal, defaultConfig))
        val idxKey = SyncValueCodec.fileKey("_2210000001", "agent_sessions/index.json")
        assertTrue(emptyRes.mergedSharedFiles.any { it.relPath == "agent_sessions/index.json" && it.content == "[]" })
        assertEquals(SyncValueCodec.hashString("[]"), emptyRes.nextBaseline.files[idxKey])

        val emptyConvo = """{"messages":[],"llmHistory":"[]"}"""
        val nonEmptyConvo = """{"messages":[{"role":"user","content":"你好"}],"llmHistory":"[]"}"""
        val baseBundle = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", """[{"id":"s1","title":"空","createdAt":1,"updatedAt":10,"empty":true}]"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_s1.json", emptyConvo),
            ),
        )
        val base = baselineOf(baseBundle)
        val local = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", """[{"id":"s1","title":"空","createdAt":1,"updatedAt":20,"empty":false}]"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_s1.json", nonEmptyConvo),
            ),
        )
        val remote = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(
                ArchiveFile("_2210000001", "agent_sessions/index.json", """[{"id":"s1","title":"改名","createdAt":1,"updatedAt":30,"empty":true}]"""),
                ArchiveFile("_2210000001", "agent_sessions/convo_s1.json", emptyConvo),
            ),
        )
        val ok = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, local, remote, defaultConfig))
        val mergedIdx = ok.mergedSharedFiles.first { it.relPath == "agent_sessions/index.json" }.content
        assertTrue(""""empty":false""" in mergedIdx || """"empty":true""" !in mergedIdx)
        assertTrue(""""title":"改名"""" in mergedIdx)
        assertEquals(nonEmptyConvo, ok.mergedSharedFiles.first { it.relPath == "agent_sessions/convo_s1.json" }.content)
    }

    @Test
    fun `supportsSessions 为 false 时保留远端会话且不写入或删除`() {
        val convoKey = SyncValueCodec.fileKey("_2210000001", "agent_sessions/convo_a.json")
        val base = SyncBaseline(files = mapOf(convoKey to "old-hash"), accountIds = listOf(accountA.accountId))
        val remote = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(ArchiveFile("_2210000001", "agent_sessions/convo_a.json", """{"messages":[],"llmHistory":"[]"}""")),
        )
        val ok = assertIs<MergeOutcome.Ok>(
            ThreeWayMerger.merge(base, SyncBundle(accounts = listOf(accountA)), remote, defaultConfig.copy(supportsSessions = false)),
        )
        assertTrue(ok.mergedSharedFiles.any { it.relPath == "agent_sessions/convo_a.json" })
        assertTrue(ok.localFileMutations.isEmpty())
        assertFalse(ok.remoteChanged)
        assertEquals("old-hash", ok.nextBaseline.files[convoKey])
    }

    @Test
    fun `syncMedia 关闭时保留远端媒体设置与基线哈希`() {
        val marker = SyncValueCodec.toBlobMarker("sha-wp")
        val wpKey = SyncValueCodec.entryKey("app_settings", "home_wallpaper_image")
        val remoteEntries = SyncLegacyMigration.encodeSharedSnapshotEntries(
            accounts = listOf(accountA),
            createdBy = "android",
            appVersion = "1.0",
            stores = listOf(StoreSnapshot("app_settings", mapOf("home_wallpaper_image" to StoreValue.S(marker), "dark_mode" to StoreValue.S("dark")))),
            files = emptyList(),
            nowMs = 1_000L,
        )
        val remote = SyncLegacyMigration.bundleFromArchiveEntries(
            entries = remoteEntries,
            profilePayload = null,
            remoteState = SyncState(accountIds = listOf(accountA.accountId)),
            downloadedBlobs = emptyMap(),
            syncMedia = false,
        )
        val base = SyncBaseline(
            keys = mapOf(
                wpKey to BaselineKeyEntry(SyncValueCodec.hashValue(StoreValue.S(marker)), 10L),
                SyncValueCodec.entryKey("app_settings", "dark_mode") to BaselineKeyEntry(SyncValueCodec.hashValue(StoreValue.S("light")), 10L),
            ),
            accountIds = listOf(accountA.accountId),
        )
        val local = SyncBundle(
            accounts = listOf(accountA),
            stores = listOf(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")))),
        )
        val ok = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(base, local, remote, defaultConfig.copy(syncMedia = false)))
        val mergedApp = ok.mergedSharedStores.first { it.rawName == "app_settings" }
        assertEquals(StoreValue.S(marker), mergedApp.keys["home_wallpaper_image"])
        assertEquals(SyncValueCodec.hashValue(StoreValue.S(marker)), ok.nextBaseline.keys[wpKey]?.hash)
    }

    @Test
    fun `远端空 agent_sessions index_json 且本地缺失时仍下发本地写入以满足快速路径`() {
        val remote = SyncBundle(
            accounts = listOf(accountA),
            files = listOf(ArchiveFile("_2210000001", "agent_sessions/index.json", "[]")),
        )
        val ok = assertIs<MergeOutcome.Ok>(ThreeWayMerger.merge(null, SyncBundle(accounts = listOf(accountA)), remote, defaultConfig))
        val idxKey = SyncValueCodec.fileKey("_2210000001", "agent_sessions/index.json")
        assertEquals(SyncValueCodec.hashString("[]"), ok.nextBaseline.files[idxKey])
        assertEquals(
            FileMutation("_2210000001", "agent_sessions/index.json", "[]"),
            ok.localFileMutations.single(),
        )
        assertTrue(ok.localChanged)

        val state = SyncState(rev = 1L, sharedSha256 = "sha1", accountIds = listOf(accountA.accountId))
        val base = ok.nextBaseline.copy(rev = 1L, sharedSha256 = "sha1")
        assertFalse(
            SyncBundleBuilder.isFastUpToDate(base, state, SyncBundle(accounts = listOf(accountA)), SyncOptions(), DeviceFormFactor.MOBILE_COMPACT),
        )
        assertTrue(
            SyncBundleBuilder.isFastUpToDate(base, state, remote, SyncOptions(), DeviceFormFactor.MOBILE_COMPACT),
        )
    }
}
