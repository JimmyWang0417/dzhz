package com.xjtu.toolbox.archive

import com.xjtu.toolbox.jiaocai1.LOCAL_PDF_PREFIX
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedArchiveImportTest {

    private val account = ArchiveAccount("2253415556", "_2253415556", "UNDERGRADUATE", 100L)
    private val fixedNow = 1_760_000_000_000L

    @Test
    fun identityOfMatchesAndroidAndDesktopFormat() {
        val manifest = ArchiveManifest(
            createdAt = "2026-10-14T08:10:56Z",
            createdBy = "harmony",
            appVersion = "5.2.0",
        )
        assertEquals("2026-10-14T08:10:56Z|harmony|1", SharedArchiveImport.identityOf(manifest))
    }

    @Test
    fun keyValueLedgerHandlesDeduplicationSpecialCharsTrimmingAndCorruption() {
        val store = FakeKvStore()
        val ledger = KeyValueArchiveImportLedger(store, maxEntries = 3)
        val tricky = "2026-10-14\nline|harmony|1"
        assertFalse(ledger.contains(tricky))

        ledger.record(tricky)
        ledger.record(tricky)
        ledger.record("id-2")
        ledger.record("id-3")
        assertTrue(ledger.contains(tricky))
        assertEquals(3, AppJson.decodeFromString<List<String>>(store.getString(SharedArchiveImport.KEY_IDENTITIES)!!).size)

        ledger.record("id-4")
        assertFalse(ledger.contains(tricky))
        assertTrue(ledger.contains("id-2"))
        assertTrue(ledger.contains("id-3"))
        assertTrue(ledger.contains("id-4"))

        store.putString(SharedArchiveImport.KEY_IDENTITIES, "{corrupt")
        assertFalse(ledger.contains("id-4"))
        ledger.record("recovered")
        assertTrue(ledger.contains("recovered"))
    }

    @Test
    fun readZipEntriesDecodesArchiveSafelyAndSkipsUnrelatedEntries() {
        val entries = mapOf(
            "manifest.json" to """{"format":"$ARCHIVE_FORMAT","version":1}""",
            "global/stores/app_settings.json" to ArchiveCodec.encodeStore(
                StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))),
                "app_settings",
                "",
            ),
            "accounts/_2253415556/files/agent_sessions/index.json" to """[{"title":"测试📖"}]""",
            AppearanceImport.optionalPath to """{"format":"$ARCHIVE_STORE_FORMAT","version":1,"store":"app_settings","suffix":"","keys":{}}""",
        )
        val storedZip = StoredArchiveZip.encode(entries)
        assertEquals(entries, SharedArchiveImport.readZipEntries(storedZip, TestJvmZipCodec))

        val deflated = deflateZip(
            entries.mapValues { it.value.encodeToByteArray() } + mapOf(
                "global/" to byteArrayOf(),
                "misc/ignore.bin" to byteArrayOf(0xc3.toByte(), 0x28),
            )
        )
        assertEquals(entries, SharedArchiveImport.readZipEntries(deflated, TestJvmZipCodec))
    }

    @Test
    fun readZipEntriesRejectsTraversalInvalidUtf8AndOversizedText() {
        for (bad in listOf("../escape", "/abs", "a/../b", "a\\b", "C:/win")) {
            val zip = deflateZip(mapOf("manifest.json" to "{}".encodeToByteArray(), bad to byteArrayOf()))
            assertFailsWith<IllegalArgumentException>(bad) {
                SharedArchiveImport.readZipEntries(zip, TestJvmZipCodec)
            }
        }
        val badUtf8 = deflateZip(mapOf("manifest.json" to byteArrayOf(0xc3.toByte(), 0x28)))
        assertFailsWith<IllegalArgumentException> {
            SharedArchiveImport.readZipEntries(badUtf8, TestJvmZipCodec)
        }
        val oversized = deflateZip(mapOf("manifest.json" to "a".repeat(20).encodeToByteArray()))
        assertFailsWith<IllegalArgumentException> {
            SharedArchiveImport.readZipEntries(oversized, TestJvmZipCodec, maxTextBytes = 10L)
        }
    }

    @Test
    fun planMergeRespectsLedgerSkipsDownloadTasksCredentialsAndLocalPdfs() {
        val entries = exportArchive(
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf("dark_mode" to StoreValue.S("dark"), "default_tab" to StoreValue.S("HOME")),
                    mapOf("dark_mode" to fixedNow + 100),
                ),
                StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S("secret"))),
            ),
            files = listOf(
                ArchiveFile(
                    "",
                    ArchiveRowFamilies.CUSTOM_COURSES_REL,
                    """[{"id":9,"accountId":"2253415556","courseName":"自习","weekBits":"101","dayOfWeek":1,"startSection":1,"endSection":2,"termCode":"2026-2027-1","createdAt":10}]""",
                ),
                ArchiveFile(
                    "",
                    ArchiveRowFamilies.DOWNLOAD_TASKS_REL,
                    """[{"id":1,"videoUrl":"https://example.invalid/v.mp4","status":"done"}]""",
                ),
                ArchiveFile(
                    "",
                    ArchiveRowFamilies.JIAOCAI_SHELF_REL,
                    """[{"ssno":"${LOCAL_PDF_PREFIX}evil","title":"Bad"},{"ssno":"12345","title":"Good Book"}]""",
                ),
                ArchiveFile("_2253415556", "agent_sessions/index.json", """[{"id":"a"}]"""),
            ),
            includeCredentials = true,
        )

        val target = FakeArchiveTarget()
        target.seed(
            StoreSnapshot(
                "app_settings",
                mapOf("dark_mode" to StoreValue.S("light"), "local_only" to StoreValue.S("keep")),
                mapOf("dark_mode" to fixedNow),
            )
        )
        val ledger = KeyValueArchiveImportLedger(FakeKvStore())

        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(
                entries = entries,
                mode = ArchiveImportMode.MERGE,
                ledger = ledger,
                skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
                skipCredentialStores = true,
                targetOf = { target },
            )
        )

        assertEquals(1, planned.plan.diff.keysAdded)
        assertEquals(1, planned.plan.diff.keysOverwritten)
        assertEquals(1, planned.plan.diff.filesAdded)
        assertEquals(1, planned.plan.diff.filesSkipped) // download_tasks.json skipped
        val shelfChange = planned.plan.diff.rows.single { it.family == ArchiveRowFamilies.Family.JIAOCAI_SHELF }
        assertEquals(1, shelfChange.added)
        assertEquals(1, shelfChange.skipped) // local-pdf-evil stripped
        assertTrue(planned.plan.diff.rows.none { it.family == ArchiveRowFamilies.Family.DOWNLOAD_TASKS })
        // Zero mutations before apply.
        assertEquals(StoreValue.S("light"), target.store("app_settings")?.keys?.get("dark_mode"))
        assertNull(target.file("_2253415556", "agent_sessions/index.json"))

        val imported = assertIs<SharedArchiveImportOutcome.Imported>(SharedArchiveImport.apply(planned))
        assertEquals(2, imported.result.keysWritten)
        assertEquals(1, imported.result.filesWritten)
        assertEquals(1, imported.result.filesSkipped)
        assertEquals(StoreValue.S("dark"), target.store("app_settings")?.keys?.get("dark_mode"))
        assertEquals(StoreValue.S("keep"), target.store("app_settings")?.keys?.get("local_only"))
        assertNull(target.store("xjtu_credentials"))
        assertNull(target.rowRaw(ArchiveRowFamilies.DOWNLOAD_TASKS_REL))
        assertEquals("""[{"id":"a"}]""", target.file("_2253415556", "agent_sessions/index.json"))
        val shelfRows = AppJson.parseToJsonElement(target.rowRaw(ArchiveRowFamilies.JIAOCAI_SHELF_REL)!!) as JsonArray
        assertEquals(listOf("12345"), shelfRows.map { ((it as JsonObject)["ssno"] as JsonPrimitive).contentOrNull })

        // Re-importing the exact same archive hits the ledger.
        val second = SharedArchiveImport.plan(entries, ArchiveImportMode.MERGE, ledger) { target }
        assertIs<SharedArchivePlanOutcome.AlreadyImported>(second)
    }

    @Test
    fun badArchivesFailDuringPlanWithoutMutatingTargetOrLedger() {
        val target = FakeArchiveTarget()
        target.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"))))
        val ledger = KeyValueArchiveImportLedger(FakeKvStore())
        val validManifest = """{"format":"$ARCHIVE_FORMAT","version":1,"createdAt":"2026-10-14T00:00:00Z","createdBy":"harmony","appVersion":"1"}"""
        val badCases = listOf(
            emptyMap(),
            mapOf("manifest.json" to """{"format":"wrong","version":1}"""),
            mapOf("manifest.json" to """{"format":"$ARCHIVE_FORMAT","version":99}"""),
            mapOf("manifest.json" to validManifest, "global/stores/app_settings.json" to "{broken"),
            mapOf(
                "manifest.json" to validManifest,
                "global/stores/app_settings.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("app_settings", mapOf("default_tab" to StoreValue.S("HOME"))),
                    "app_settings",
                    "",
                ),
                "global/files/courses/custom_courses.json" to "{not-an-array",
            ),
        )
        for (bad in badCases) {
            val outcome = SharedArchiveImport.run(bad, ledger = ledger) { target }
            assertIs<SharedArchiveImportOutcome.Failed>(outcome)
            assertEquals(StoreValue.S("light"), target.store("app_settings")?.keys?.get("dark_mode"))
            assertNull(target.store("app_settings")?.keys?.get("default_tab"))
        }
    }

    @Test
    fun mirrorModeAlignsDeclaredStoresAndFilesWhileProtectingRedLines() {
        val target = FakeArchiveTarget()
        target.seed(
            StoreSnapshot(
                "app_settings",
                mapOf(
                    "dark_mode" to StoreValue.S("light"),
                    "stale_key" to StoreValue.S("remove-me"),
                ),
                mapOf("dark_mode" to fixedNow + 10_000),
            )
        )
        target.seed(StoreSnapshot("library_favorites", mapOf("favorite_seats" to StoreValue.SetValue(listOf("A1")))))
        target.seed(StoreSnapshot("xjtu_credentials", mapOf("token" to StoreValue.S("keep-secret"))))
        target.seedFile("_2253415556", "agent_sessions/index.json", """[{"id":"old"}]""")
        target.seedFile("_2253415556", "agent_sessions/convo_stale.json", """{"id":"stale"}""")
        target.seedRow(
            ArchiveRowFamilies.JIAOCAI_SHELF_REL,
            """[{"ssno":"12345","title":"Old Title"},{"ssno":"99999","title":"Local Only"}]""",
        )

        val entries = exportArchive(
            stores = listOf(
                StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))),
                StoreSnapshot("xjtu_credentials", emptyMap()),
            ),
            files = listOf(
                ArchiveFile("_2253415556", "agent_sessions/index.json", """[{"id":"new"}]"""),
                ArchiveFile(
                    "",
                    ArchiveRowFamilies.JIAOCAI_SHELF_REL,
                    """[{"ssno":"12345","title":"New Title"}]""",
                ),
            ),
            includeCredentials = true,
        )

        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(entries, ArchiveImportMode.MIRROR, targetOf = { target })
        )
        assertEquals(1, planned.plan.diff.keysDeleted)
        assertEquals(1, planned.plan.diff.keysProtected)
        assertEquals(1, planned.plan.diff.filesDeleted)

        val outcome = assertIs<SharedArchiveImportOutcome.Imported>(SharedArchiveImport.apply(planned))
        assertEquals(1, outcome.result.keysDeleted)
        assertEquals(1, outcome.result.filesDeleted)
        assertEquals(setOf("dark_mode"), target.store("app_settings")?.keys?.keys)
        assertEquals(StoreValue.S("dark"), target.store("app_settings")?.keys?.get("dark_mode"))
        // Undeclared store untouched, red-line store protected.
        assertNotNull(target.store("library_favorites"))
        assertEquals(StoreValue.S("keep-secret"), target.store("xjtu_credentials")?.keys?.get("token"))
        assertEquals("""[{"id":"new"}]""", target.file("_2253415556", "agent_sessions/index.json"))
        assertNull(target.file("_2253415556", "agent_sessions/convo_stale.json"))
        val shelf = AppJson.parseToJsonElement(target.rowRaw(ArchiveRowFamilies.JIAOCAI_SHELF_REL)!!) as JsonArray
        val titles = shelf.associate { obj ->
            val o = obj as JsonObject
            (o["ssno"] as JsonPrimitive).content to (o["title"] as JsonPrimitive).content
        }
        assertEquals(mapOf("12345" to "New Title", "99999" to "Local Only"), titles)
    }

    @Test
    fun applyRollsBackOnPartialFailureInBothMergeAndMirrorModes() {
        for (mode in listOf(ArchiveImportMode.MERGE, ArchiveImportMode.MIRROR)) {
            val target = FakeArchiveTarget()
            target.seed(
                StoreSnapshot(
                    "app_settings",
                    mapOf("dark_mode" to StoreValue.S("light"), "stale" to StoreValue.S("orig")),
                    mapOf("dark_mode" to 1L),
                )
            )
            target.seedFile("_2253415556", "agent_sessions/index.json", """[{"id":"orig"}]""")
            target.seedRow(ArchiveRowFamilies.JIAOCAI_SHELF_REL, """[{"ssno":"111","title":"Orig"}]""")
            val before = target.snapshotState()

            val entries = exportArchive(
                stores = listOf(
                    StoreSnapshot(
                        "app_settings",
                        mapOf("dark_mode" to StoreValue.S("dark"), "default_tab" to StoreValue.S("HOME")),
                        mapOf("dark_mode" to fixedNow + 100),
                    ),
                ),
                files = listOf(
                    ArchiveFile("_2253415556", "agent_sessions/index.json", """[{"id":"new"}]"""),
                    ArchiveFile("_2253415556", "agent_sessions/convo_new.json", """{"id":"new"}"""),
                    ArchiveFile(
                        "",
                        ArchiveRowFamilies.JIAOCAI_SHELF_REL,
                        """[{"ssno":"222","title":"Added"}]""",
                    ),
                ),
            )
            val ledger = KeyValueArchiveImportLedger(FakeKvStore())
            val planned = assertIs<SharedArchivePlanOutcome.Planned>(
                SharedArchiveImport.plan(entries, mode, ledger) { target }
            )
            target.failWriteRows = true

            val outcome = assertIs<SharedArchiveImportOutcome.Failed>(SharedArchiveImport.apply(planned))
            assertTrue(outcome.reason.contains(SettingsStrings.current.archiveRollbackAll), outcome.reason)
            assertEquals(before, target.snapshotState(), "mode=$mode 必须完整回滚")
            assertFalse(ledger.contains(planned.identity))
        }
    }

    @Test
    fun applyRollsBackWhenSessionSwitchesMidImport() {
        val target = FakeArchiveTarget()
        target.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")), mapOf("dark_mode" to 1L)))
        val before = target.snapshotState()
        val entries = exportArchive(
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf("dark_mode" to StoreValue.S("dark"), "default_tab" to StoreValue.S("HOME")),
                    mapOf("dark_mode" to fixedNow + 100),
                ),
            ),
            files = listOf(ArchiveFile("_2253415556", "agent_sessions/convo_1.json", """{"id":"1"}""")),
        )
        val ledger = KeyValueArchiveImportLedger(FakeKvStore())
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(entries, ArchiveImportMode.MERGE, ledger) { target }
        )
        var calls = 0
        val outcome = assertIs<SharedArchiveImportOutcome.Failed>(
            SharedArchiveImport.apply(planned) { ++calls <= 2 }
        )
        assertTrue(outcome.reason.contains(SettingsStrings.current.archiveRollbackAll), outcome.reason)
        assertEquals(before, target.snapshotState())
        assertFalse(ledger.contains(planned.identity))
    }

    @Test
    fun applyReportsUnrestoredCountWhenRollbackPartiallyFailsAndIgnoresLedgerWriteError() {
        val target = FakeArchiveTarget()
        target.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light")), mapOf("dark_mode" to 1L)))
        val entries = exportArchive(
            stores = listOf(
                StoreSnapshot(
                    "app_settings",
                    mapOf("dark_mode" to StoreValue.S("dark"), "default_tab" to StoreValue.S("HOME")),
                    mapOf("dark_mode" to fixedNow + 100),
                ),
            ),
            files = listOf(ArchiveFile("_2253415556", "agent_sessions/convo_1.json", """{"id":"1"}""")),
        )
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(entries, ArchiveImportMode.MERGE) { target }
        )
        target.failPutFile = true
        target.failRemoveKey = true
        val failed = assertIs<SharedArchiveImportOutcome.Failed>(SharedArchiveImport.apply(planned))
        assertTrue(failed.reason.contains(SettingsStrings.current.archiveRollbackPartial(1)), failed.reason)

        val healthy = FakeArchiveTarget()
        val throwingLedger = object : ArchiveImportLedger {
            override fun contains(identity: String) = false
            override fun record(identity: String) = error("ledger unavailable")
        }
        val imported = SharedArchiveImport.run(entries, ledger = throwingLedger) { healthy }
        assertIs<SharedArchiveImportOutcome.Imported>(imported)
        assertEquals(StoreValue.S("dark"), healthy.store("app_settings")?.keys?.get("dark_mode"))
    }

    @Test
    fun storeIdentityMustMatchPathAndCredentialPolicyIncludesRawName() {
        val snapshot = StoreSnapshot("xjtu_credentials", mapOf("token" to StoreValue.S("value")))
        for ((path, body) in listOf(
            ArchivePaths.storePath("settings", "") to ArchiveCodec.encodeStore(snapshot, "xjtu_credentials", ""),
            ArchivePaths.storePath("xjtu", "_other") to ArchiveCodec.encodeStore(snapshot, "xjtu", "_credentials"),
        )) {
            val entries = exportArchive() + (path to body)
            assertIs<ArchiveInspection.Failed>(StoreArchive.inspect(archiveSourceOf(entries)))
            assertIs<SharedArchivePlanOutcome.Failed>(
                SharedArchiveImport.plan(entries, skipCredentialStores = true) { error("must not open target") }
            )
        }
        val entries = exportArchive() + (
            ArchivePaths.storePath("xjtu", "_credentials") to ArchiveCodec.encodeStore(snapshot, "xjtu", "_credentials")
        )
        val target = FakeArchiveTarget()
        val result = SharedArchiveImport.run(entries, ArchiveImportMode.MIRROR, skipCredentialStores = true) { target }
        assertIs<SharedArchiveImportOutcome.Imported>(result)
        assertNull(target.store(snapshot.rawName))
    }

    @Test
    fun textOnlyMirrorKeepsBinaryAssetsAndStillDeletesStaleText() {
        val entries = exportArchive(files = listOf(ArchiveFile("", "themes/id/theme.json", "{}")))
        val binary = "themes/id/background.webp"
        val zip = deflateZip(entries.mapValues { it.value.encodeToByteArray() } +
            (ArchivePaths.filePath("", binary) to byteArrayOf(-1, 0, 1)))
        val projected = SharedArchiveImport.readZipEntries(zip, TestJvmZipCodec)
        val target = FakeArchiveTarget().apply {
            seedFile("", binary, "image")
            seedFile("", "themes/id/font.TTF", "font")
            seedFile("", "themes/id/old.json", "old")
        }
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(projected, ArchiveImportMode.MIRROR) { target }
        )
        assertEquals(1, planned.plan.diff.filesDeleted)
        assertIs<SharedArchiveImportOutcome.Imported>(SharedArchiveImport.apply(planned))
        assertEquals("image", target.file("", binary))
        assertEquals("font", target.file("", "themes/id/font.TTF"))
        assertNull(target.file("", "themes/id/old.json"))
        val full = archiveSourceOfBytes(entries.mapValues { it.value.encodeToByteArray() })
        val fullPlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(full, target, ArchiveImportMode.MIRROR))
        assertEquals(2, fullPlan.plan.diff.filesDeleted)
    }

    @Test
    fun privateStoresCannotCrossDevicesOrBeReplacedByMirror() {
        val names = listOf(SharedArchiveImport.LEDGER_STORE, "mobile_schedule_guest", "mobile_schedule_account_fixture")
        val local = names.map { StoreSnapshot(it, mapOf("local" to StoreValue.S("keep"))) }
        val entries = exportArchive(stores = local, includeCredentials = true)
        val target = FakeArchiveTarget()
        local.forEach(target::seed)
        val imported = entries.toMutableMap()
        for (name in names) {
            val path = ArchivePaths.storePath(name, "")
            assertFalse(path in entries)
            assertTrue(ArchiveRedLines.isProtected(name))
            imported[path] = ArchiveCodec.encodeStore(StoreSnapshot(name, mapOf("extra" to StoreValue.I(1))), name, "")
        }
        val before = target.snapshotState()
        assertIs<SharedArchiveImportOutcome.Imported>(
            SharedArchiveImport.run(imported, ArchiveImportMode.MIRROR) { target }
        )
        assertEquals(before, target.snapshotState())
    }

    @Test
    fun preflightOnlyChecksSelectedGlobalRowFiles() {
        val target = FakeArchiveTarget()
        val entries = exportArchive(files = listOf(
            ArchiveFile("", ArchiveRowFamilies.DOWNLOAD_TASKS_REL, "unavailable"),
            ArchiveFile(account.suffix, ArchiveRowFamilies.JIAOCAI_SHELF_REL, "account data"),
        ))
        val result = SharedArchiveImport.run(
            entries,
            skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
        ) { target }
        assertIs<SharedArchiveImportOutcome.Imported>(result)
        assertEquals("account data", target.file(account.suffix, ArchiveRowFamilies.JIAOCAI_SHELF_REL))
        assertEquals(1, result.result.filesSkipped)
    }

    @Test
    fun rollbackNeverReplaysRowsIntoAnotherPartition() {
        val original = FakeArchiveTarget()
        var partition = "first"
        var undoCalls = 0
        val target = object : ArchiveImportTarget by original {
            override fun rowAccountPartition() = partition
            override fun undoRows(relPath: String, undo: RowsUndo): Boolean {
                undoCalls++
                return true
            }
        }
        val ledger = KeyValueArchiveImportLedger(FakeKvStore())
        val rel = ArchiveRowFamilies.JIAOCAI_SHELF_REL
        val entries = exportArchive(files = listOf(ArchiveFile("", rel, """[{"ssno":"12345"}]""")))
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(entries, ledger = ledger) { target }
        )
        val result = SharedArchiveImport.apply(planned) {
            if (original.rowRaw(rel) != null) partition = "second"
            partition == "first"
        }
        assertIs<SharedArchiveImportOutcome.Failed>(result)
        assertTrue(result.reason.contains(SettingsStrings.current.archiveRollbackPartial(1)), result.reason)
        assertEquals(0, undoCalls)
        assertFalse(ledger.contains(planned.identity))
    }

    @Test
    fun evenAnEmptyPlanRechecksSessionBeforeRecordingLedger() {
        val ledger = KeyValueArchiveImportLedger(FakeKvStore())
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(exportArchive(), ledger = ledger) { FakeArchiveTarget() }
        )
        var current = true
        val result = SharedArchiveImport.apply(planned) { current.also { current = false } }
        assertIs<SharedArchiveImportOutcome.Failed>(result)
        assertFalse(ledger.contains(planned.identity))
    }

    @Test
    fun optionalAppearanceIsFillOnlyAndDetectsConcurrentConflict() {
        val target = FakeArchiveTarget()
        target.seed(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("light"))))
        val entries = mapOf(
            "manifest.json" to ArchiveCodec.encodeManifest(
                ArchiveManifest(createdAt = "2026-10-14T08:10:56Z", createdBy = "harmony", appVersion = "1")
            ),
            AppearanceImport.optionalPath to ArchiveCodec.encodeStore(
                StoreSnapshot("app_settings", mapOf("nav_bar_style" to StoreValue.S("classic"))),
                "app_settings",
                "",
            ),
        )
        val planned = assertIs<SharedArchivePlanOutcome.Planned>(
            SharedArchiveImport.plan(entries, ArchiveImportMode.MIRROR) { target }
        )
        assertEquals(1, planned.plan.diff.keysAdded)
        assertEquals(0, planned.plan.diff.keysDeleted)

        val bytes = archiveSourceOfBytes(entries.mapValues { it.value.encodeToByteArray() })
        val bytePlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(bytes, target, ArchiveImportMode.MIRROR))
        assertEquals(planned.plan.diff, bytePlan.plan.diff)

        target.putKey("app_settings", "nav_bar_style", StoreValue.S("floating"), null)
        val conflict = SharedArchiveImport.apply(planned)
        assertIs<SharedArchiveImportOutcome.Failed>(conflict)
        assertEquals(StoreValue.S("floating"), target.store("app_settings")?.keys?.get("nav_bar_style"))
    }

    private fun exportArchive(
        stores: List<StoreSnapshot> = emptyList(),
        files: List<ArchiveFile> = emptyList(),
        includeCredentials: Boolean = false,
    ): Map<String, String> = StoreArchive.export(
        accounts = listOf(account),
        createdBy = "android",
        appVersion = "5.2.0",
        stores = stores,
        files = files,
        options = ExportOptions(includeCredentials = includeCredentials, now = { fixedNow }),
    )

    private fun deflateZip(entries: Map<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }
}

private object TestJvmZipCodec : BoundedZip.Codec {
    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
        var value = previous.inv()
        for (i in 0 until count) {
            value = value xor chunk[i].toUByte().toUInt()
            repeat(8) { value = (value shr 1) xor if (value and 1u != 0u) 0xedb88320u else 0u }
        }
        return value.inv()
    }

    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        val inflater = Inflater(true)
        try {
            inflater.setInput(input, offset, length)
            val buffer = ByteArray(4096)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count > 0) emit(buffer, count) else require(inflater.finished())
            }
            require(inflater.remaining == 0)
        } finally {
            inflater.end()
        }
    }
}

private class FakeKvStore : KeyValueStore {
    private val map = linkedMapOf<String, String>()
    override fun getString(key: String): String? = map[key]
    override fun putString(key: String, value: String?) {
        if (value == null) map.remove(key) else map[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = map[key]?.toBooleanStrictOrNull() ?: default
    override fun putBoolean(key: String, value: Boolean) { map[key] = value.toString() }
    override fun getInt(key: String, default: Int): Int = map[key]?.toIntOrNull() ?: default
    override fun putInt(key: String, value: Int) { map[key] = value.toString() }
    override fun getStringSet(key: String): Set<String>? = map[key]?.let { AppJson.decodeFromString(it) }
    override fun putStringSet(key: String, value: Set<String>) { map[key] = AppJson.encodeToString(value) }
    override fun remove(key: String) { map.remove(key) }
    override fun contains(key: String): Boolean = key in map
    override fun keys(): Set<String> = map.keys.toSet()
    override fun clear() { map.clear() }
}

private class FakeArchiveTarget : ArchiveImportTarget {
    private val stores = linkedMapOf<String, StoreSnapshot>()
    private val files = linkedMapOf<Pair<String, String>, String>()
    private val rows = linkedMapOf<String, String>()

    var failPutFile = false
    var failWriteRows = false
    var failRemoveKey = false

    fun seed(snapshot: StoreSnapshot) { stores[snapshot.rawName] = snapshot }
    fun seedFile(suffix: String, relPath: String, content: String) { files[suffix to relPath] = content }
    fun seedRow(relPath: String, raw: String) { rows[relPath] = raw }
    fun store(rawName: String): StoreSnapshot? = stores[rawName]
    fun file(suffix: String, relPath: String): String? = files[suffix to relPath]
    fun rowRaw(relPath: String): String? = rows[relPath]
    fun snapshotState() = Triple(stores.toMap(), files.toMap(), rows.toMap())

    override fun readStore(rawName: String): StoreSnapshot? = stores[rawName]

    override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
        val old = stores[rawName]
        val nextKeys = linkedMapOf<String, StoreValue>().apply {
            old?.keys?.let(::putAll)
            put(key, value)
        }
        val nextAt = linkedMapOf<String, Long>().apply {
            old?.writtenAt?.let(::putAll)
            if (at != null) put(key, at) else remove(key)
        }
        stores[rawName] = StoreSnapshot(rawName, nextKeys, nextAt)
    }

    override fun removeKey(rawName: String, key: String): Boolean {
        if (failRemoveKey) return false
        val old = stores[rawName] ?: return true
        val nextKeys = old.keys - key
        val nextAt = old.writtenAt - key
        if (nextKeys.isEmpty()) stores.remove(rawName) else stores[rawName] = StoreSnapshot(rawName, nextKeys, nextAt)
        return true
    }

    override fun readFile(suffix: String, relPath: String): String? =
        if (suffix.isEmpty() && ArchiveRowFamilies.of(relPath) != null) rows[relPath] else files[suffix to relPath]

    override fun putFile(suffix: String, relPath: String, content: String) {
        if (failPutFile) error("disk full")
        if (suffix.isEmpty() && ArchiveRowFamilies.of(relPath) != null) rows[relPath] = content
        else files[suffix to relPath] = content
    }

    override fun listFiles(suffix: String, family: String): List<String> =
        files.keys.filter { it.first == suffix && it.second.startsWith("$family/") }.map { it.second }.sorted()

    override fun removeFile(suffix: String, relPath: String): Boolean {
        files.remove(suffix to relPath)
        return true
    }

    override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>): RowsUndo {
        if (failWriteRows) error("row write failed")
        val family = requireNotNull(ArchiveRowFamilies.of(relPath))
        val before = rows[relPath]
        rows[relPath] = ArchiveRowFamilies.applyRows(family, before, add, replace)
        return RowsUndo.Snapshot(before)
    }

    override fun undoRows(relPath: String, undo: RowsUndo): Boolean {
        val snap = undo as? RowsUndo.Snapshot ?: return false
        if (snap.before == null) rows.remove(relPath) else rows[relPath] = snap.before
        return true
    }
}
