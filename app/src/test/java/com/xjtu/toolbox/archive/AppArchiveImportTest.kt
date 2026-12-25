package com.xjtu.toolbox.archive

import android.content.SharedPreferences
import kotlinx.serialization.json.encodeToJsonElement
import com.xjtu.toolbox.data.InMemorySharedPreferences
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.settings.SettingsStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 导入写侧接到 `:feature:settings` 的 [StoreArchive.import] 后 `:app` 侧该成立的几条。 */
class AppArchiveImportTest {


    @Test
    fun partialAppearanceZipCannotMirrorTheWholeSettingsStore() {
        fun prefs() = object : ProcessSnapshotStore, KeyValueStore by PrefsKeyValueStore(InMemorySharedPreferences()) {
            override fun <T> withFreshSnapshot(block: () -> T) = block()
        }
        val original = prefs().apply {
            putString("dark_mode", "dark")
            putString("nav_bar_style", "classic")
            putBoolean("reduced_effects", true)
            putInt("hero_seed", 73)
            putString("hero_background", "custom")
            putString("network_mode", "private-network")
            putString("hero_image", "private-image")
            putString("account", "private-id")
        }
        val entries = ArchiveIo.unzip(requireNotNull(PortablePreferences.export("harmony", "test", original) { prefs() }))
        assertEquals(setOf("manifest.json", "optional/appearance.json"), entries.keys)
        assertFalse(entries.values.any { "private-" in it || "hero_background" in it })
        val source = archiveSourceOf(entries)
        assertTrue(source.storeNames().isEmpty() && source.filePaths().isEmpty())
        for (mode in ArchiveImportMode.entries) {
            val local = Prefs()
            val app = local.of("app_settings")
            app.edit().putString("network_mode", "vpn").putInt("eula_accepted_version", 4)
                .putString("dark_mode", "light").commit()
            val target = AppArchiveImportTarget(prefsOf = local::of, storeBackend = local.backend, files = null)
            val alias = ArchiveCodec.encodeStore(StoreSnapshot("app_settings", emptyMap()), "app", "_settings")
            val conflict = archiveSourceOf(entries + ("global/stores/app.json" to alias))
            assertTrue(StoreArchive.plan(conflict, target, mode) is ArchivePlanOutcome.Failed)
            val planned = StoreArchive.plan(source, target, mode) as ArchivePlanOutcome.Ok
            app.edit().putInt("hero_seed", 91).commit()
            assertTrue(StoreArchive.apply(planned.plan, target) is ImportResult.Failed)
            assertEquals(91, app.getInt("hero_seed", 0))
            assertFalse(app.contains("nav_bar_style"))
            app.edit().remove("hero_seed").commit()
            assertTrue(StoreArchive.import(source, target, mode) is ImportResult.Ok)
            assertEquals("vpn", app.getString("network_mode", null))
            assertEquals(4, app.getInt("eula_accepted_version", 0))
            assertEquals("light", app.getString("dark_mode", null))
            assertEquals("classic", app.getString("nav_bar_style", null))
            assertTrue(app.getBoolean("reduced_effects", false))
            assertEquals(73, app.getInt("hero_seed", 0))
            assertFalse(app.contains("account"))
        }
    }

    @Test
    fun harmonyPreferenceZipRestoresAndroidBooleansWithoutTouchingUndeclaredStores() {
        val haptics = "haptics_prefs"
        val reader = "jiaocai1_reader_prefs"
        val bytes = requireNotNull(PortablePreferences.export("harmony", "test") { name ->
            val values = when (name) {
                haptics -> mapOf("enabled" to "false")
                reader -> mapOf("vertical_scroll" to "true")
                "venue_favorites" -> emptyMap()
                else -> error("Unexpected export store: $name")
            }
            // 鸿蒙的偏好值以字符串保存，Android 必须按布尔类型写入。
            object : ProcessSnapshotStore {
                override fun <T> withFreshSnapshot(block: () -> T) = block()
                override fun keys() = values.keys
                override fun contains(key: String) = key in values
                override fun getString(key: String) = values[key]
                override fun getBoolean(key: String, default: Boolean) = values[key]?.toBooleanStrictOrNull() ?: default
                override fun getInt(key: String, default: Int) = error("Unexpected type")
                override fun getStringSet(key: String) = error("Unexpected type")
                override fun putString(key: String, value: String?) = error("Read only")
                override fun putBoolean(key: String, value: Boolean) = error("Read only")
                override fun putInt(key: String, value: Int) = error("Read only")
                override fun putStringSet(key: String, value: Set<String>) = error("Read only")
                override fun remove(key: String) = error("Read only")
                override fun clear() = error("Read only")
            }
        })
        val entries = ArchiveIo.unzip(bytes)
        assertEquals(setOf("manifest.json", "global/stores/$haptics.json", "global/stores/$reader.json"), entries.keys)
        val source = archiveSourceOf(entries)
        val manifest = (StoreArchive.inspect(source) as ArchiveInspection.Ok).manifest
        assertTrue(manifest.accounts.isEmpty())
        assertEquals("harmony", manifest.createdBy)

        for (mode in listOf(ArchiveImportMode.MERGE, ArchiveImportMode.MIRROR)) {
            val local = Prefs()
            local.of("app_settings").edit().putString("dark_mode", "light").commit()
            local.of("schedule_cache_A").edit().putString("schedule_current_term", "2026-2027-1").commit()
            val before = local.snapshot()
            val target = AppArchiveImportTarget(prefsOf = local::of, storeBackend = local.backend, files = null)
            val result = StoreArchive.import(source, target, mode)
            assertEquals(ImportResult.Ok(keysWritten = 2, keysKept = 0, filesWritten = 0), result)
            assertFalse(local.of(haptics).getBoolean("enabled", true))
            assertTrue(local.of(reader).getBoolean("vertical_scroll", false))
            assertEquals(before + mapOf(
                haptics to mapOf("enabled" to false),
                reader to mapOf("vertical_scroll" to true),
            ), local.snapshot())
        }
    }

    @Test
    fun harmonyVenueZipRestoresRealStringSetsInBothAndroidModes() {
        val base = "venue_favorites"
        val key = "favorite_venue_ids"
        for (ids in listOf(emptySet(), setOf("42"), setOf("12", "7"))) {
            val bytes = requireNotNull(PortablePreferences.export("harmony", "test") { name ->
                val values = if (name == base) mapOf(key to kotlinx.serialization.json.Json.encodeToString(ids))
                    else emptyMap()
                object : ProcessSnapshotStore, KeyValueStore by PrefsKeyValueStore(InMemorySharedPreferences()) {
                    override fun <T> withFreshSnapshot(block: () -> T) = block()
                    override fun keys() = values.keys
                    override fun getString(key: String) = values[key]
                    override fun getStringSet(key: String) =
                        getString(key)?.let { kotlinx.serialization.json.Json.decodeFromString<Set<String>>(it) }
                }
            })
            val entries = ArchiveIo.unzip(bytes)
            val path = "global/stores/$base.json"
            assertEquals(setOf("manifest.json", path), entries.keys)
            assertEquals(StoreValue.SetValue(ids.sorted()), ArchiveCodec.decodeStore(entries.getValue(path)).snapshot.keys[key])
            for (mode in listOf(ArchiveImportMode.MERGE, ArchiveImportMode.MIRROR)) {
                val local = Prefs()
                val target = AppArchiveImportTarget(prefsOf = local::of, storeBackend = local.backend, files = null)
                val result = StoreArchive.import(archiveSourceOf(entries), target, mode)
                assertEquals(ImportResult.Ok(keysWritten = 1, keysKept = 0, filesWritten = 0), result)
                assertEquals(ids, local.of(base).getStringSet(key, null))
            }
        }
    }

    @Test
    fun androidRoomZipFeedsTheSharedCourseMerge() = kotlinx.coroutines.runBlocking {
        val row = com.xjtu.toolbox.schedule.CustomCourseEntity(
            id = 71, accountId = "A", courseName = "实验", teacher = "老师", location = "北楼",
            weekBits = "101", dayOfWeek = 2, startSection = 3, endSection = 4,
            startMinuteOfDay = 510, endMinuteOfDay = 585, termCode = "2026-2027-1",
            note = "带教材", createdAt = 1200,
        )
        val entries = AppArchiveHost.assemble(
            accounts = listOf("A", "B").map { ArchiveAccount(it, ArchiveNames.suffixFor(it), "UNDERGRADUATE", 1) },
            stores = emptyList(),
            files = listOf(RoomArchiveFamilies.customCoursesFile(listOf(row, row.copy(id = 72, accountId = "B")))),
            appVersion = "test",
        )
        val fromZip = ArchiveIo.unzip(ArchiveIo.zip(entries))
        val store = com.xjtu.toolbox.schedule.KeyValueCustomCourseStore(PrefsKeyValueStore(InMemorySharedPreferences()), "A")
        val preview = requireNotNull(CourseArchiveImport.preview(fromZip, "A", store))
        assertTrue(store.getAll("A").isEmpty())
        preview.applyTo(store) { true }
        val saved = store.getAll("A").single()
        assertEquals(1L, saved.id)
        assertEquals(row.toArchiveJson(), com.xjtu.toolbox.util.AppJson.encodeToJsonElement(saved.copy(id = row.id)))
        assertNull(CourseArchiveImport.preview(fromZip, "A", store))
        val exported = requireNotNull(CourseArchiveExport.prepare("A", "UNDERGRADUATE", "harmony", "test", store) { true })
        val restored = ArchiveIo.unzip(exported)
        assertEquals(CourseArchiveImport.paths, restored.keys)
        val path = ArchivePaths.filePath("", ArchiveRowFamilies.CUSTOM_COURSES_REL)
        assertEquals(row.copy(id = saved.id), RoomArchiveFamilies.customCoursesFrom(restored.getValue(path)).single())
    }

    @Test
    fun `A4 导入之后原来的读法读得到档案里那条`() {
        val source = Prefs()
        SettingsStore(PrefsKeyValueStore(source.of("app_settings"))).apply {
            darkMode = "dark"
            showQuickActions = false
            scheduleSource = "jwxt"
        }
        val entries = archiveOf(source.backend.readStore("app_settings")!!)

        val local = Prefs()
        val outcome = importInto(local, entries)

        assertTrue("$outcome", outcome is ArchiveImportOutcome.Imported)
        val settings = SettingsStore(PrefsKeyValueStore(local.of("app_settings")))
        assertEquals("dark", settings.darkMode)
        assertFalse(settings.showQuickActions)
        assertEquals("jwxt", settings.scheduleSource)
    }

    @Test
    fun `A4 set 值按 putStringSet 落地 读回来还是集合`() {
        val entries = archiveOf(
            StoreSnapshot("library_favorites", mapOf("favorite_seats" to StoreValue.SetValue(listOf("A-101", "B-2")))),
        )
        val local = Prefs()
        val outcome = importInto(local, entries)

        assertEquals(ImportResult.Ok(keysWritten = 1, keysKept = 0, filesWritten = 0), (outcome as ArchiveImportOutcome.Imported).result)
        // 写成逗号串的话这一句就 ClassCastException 了（`getStringSet` 的属性就是「它必须真是集合」）
        assertEquals(setOf("A-101", "B-2"), local.of("library_favorites").getStringSet("favorite_seats", null))
    }


    @Test
    fun `A6 端内独有的键不变 档案有的写进来 缺 at 时本端胜`() {
        val local = Prefs()
        local.of("app_settings").edit()
            .putString("dark_mode", "light")
            .putInt("eula_accepted_version", 4)
            .commit()
        // 档案里：一条端内没有的键（写进来）+ 一条与端内不同但**没有 at** 的键（本端胜）
        val entries = archiveOf(
            StoreSnapshot("app_settings", mapOf("default_tab" to StoreValue.S("HOME"), "dark_mode" to StoreValue.S("dark"))),
        )

        val outcome = importInto(local, entries)

        assertEquals(ImportResult.Ok(keysWritten = 1, keysKept = 1, filesWritten = 0), (outcome as ArchiveImportOutcome.Imported).result)
        assertEquals("HOME", local.of("app_settings").getString("default_tab", null))
        assertEquals("light", local.of("app_settings").getString("dark_mode", null))
        assertEquals(4, local.of("app_settings").getInt("eula_accepted_version", 0))
    }

    @Test
    fun `Android 侧有 writtenAt 时较新者胜 任一侧缺 writtenAt 时本端胜`() {
        // 1) 本端 writtenAt 更旧 → 档案覆盖并更新 writtenAt
        val olderLocal = Prefs()
        olderLocal.of("schedule_cache_2253415556").edit().putString("schedule_current_term", "2026-2027-1").commit()
        olderLocal.recordAt("schedule_cache_2253415556", "schedule_current_term", FIXED_NOW - 10)
        val entriesNewer = archiveOf(
            StoreSnapshot(
                "schedule_cache_2253415556",
                mapOf("schedule_current_term" to StoreValue.S("2027-2028-1")),
                mapOf("schedule_current_term" to FIXED_NOW + 10),
            ),
        )
        val winArchive = importInto(olderLocal, entriesNewer)
        assertEquals(ImportResult.Ok(keysWritten = 1, keysKept = 0, filesWritten = 0), (winArchive as ArchiveImportOutcome.Imported).result)
        assertEquals("2027-2028-1", olderLocal.of("schedule_cache_2253415556").getString("schedule_current_term", null))
        assertEquals(FIXED_NOW + 10, olderLocal.writtenAtOf("schedule_cache_2253415556")["schedule_current_term"])

        // 2) 本端 writtenAt 更新 → 本端胜
        val newerLocal = Prefs()
        newerLocal.of("schedule_cache_2253415556").edit().putString("schedule_current_term", "2026-2027-1").commit()
        newerLocal.recordAt("schedule_cache_2253415556", "schedule_current_term", FIXED_NOW + 100)
        val winLocal = importInto(newerLocal, entriesNewer)
        assertEquals(ImportResult.Ok(keysWritten = 0, keysKept = 1, filesWritten = 0), (winLocal as ArchiveImportOutcome.Imported).result)
        assertEquals("2026-2027-1", newerLocal.of("schedule_cache_2253415556").getString("schedule_current_term", null))
        assertEquals(FIXED_NOW + 100, newerLocal.writtenAtOf("schedule_cache_2253415556")["schedule_current_term"])

        // 3) 本端缺 writtenAt → 本端胜（即使档案带较新 at）
        val missingLocalAt = Prefs()
        missingLocalAt.of("schedule_cache_2253415556").edit().putString("schedule_current_term", "2026-2027-1").commit()
        val keepLocal = importInto(missingLocalAt, entriesNewer)
        assertEquals(ImportResult.Ok(keysWritten = 0, keysKept = 1, filesWritten = 0), (keepLocal as ArchiveImportOutcome.Imported).result)
        assertEquals("2026-2027-1", missingLocalAt.of("schedule_cache_2253415556").getString("schedule_current_term", null))

        // 4) 档案缺 writtenAt → 本端胜（即使本端带 writtenAt）
        val missingArchiveAt = Prefs()
        missingArchiveAt.of("schedule_cache_2253415556").edit().putString("schedule_current_term", "2026-2027-1").commit()
        missingArchiveAt.recordAt("schedule_cache_2253415556", "schedule_current_term", FIXED_NOW - 10)
        val entriesNoAt = archiveOf(
            StoreSnapshot("schedule_cache_2253415556", mapOf("schedule_current_term" to StoreValue.S("2027-2028-1"))),
        )
        val keepLocalNoAt = importInto(missingArchiveAt, entriesNoAt)
        assertEquals(ImportResult.Ok(keysWritten = 0, keysKept = 1, filesWritten = 0), (keepLocalNoAt as ArchiveImportOutcome.Imported).result)
        assertEquals("2026-2027-1", missingArchiveAt.of("schedule_cache_2253415556").getString("schedule_current_term", null))

        // 5) putKey(..., at = null) 会清除旧 writtenAt，避免回滚残留
        val target = AppArchiveImportTarget(
            prefsOf = { olderLocal.of(it) },
            storeBackend = olderLocal.backend,
            files = null,
            recordWrittenAt = { s, k, at -> olderLocal.recordAt(s, k, at) },
            removeWrittenAt = { s, k -> olderLocal.removeAt(s, k) },
        )
        target.putKey("schedule_cache_2253415556", "schedule_current_term", StoreValue.S("restored"), null)
        assertNull(olderLocal.writtenAtOf("schedule_cache_2253415556")["schedule_current_term"])
        assertTrue(target.removeKey("schedule_cache_2253415556", "schedule_current_term"))
        assertNull(olderLocal.of("schedule_cache_2253415556").getString("schedule_current_term", null))
    }


    @Test
    fun `A7 坏档案端内零改动且不落已导入标记`() {
        val cases = listOf(
            "空目录" to emptyMap(),
            "缺 manifest 但有 store" to mapOf(
                "global/stores/app_settings.json" to
                    """{"format":"xjtu-toolbox/store","version":1,"store":"app_settings","suffix":"","keys":{"dark_mode":{"t":"s","v":"dark"}}}""",
            ),
            "version 不认识" to mapOf("manifest.json" to """{"format":"xjtu-toolbox-archive","version":99}"""),
            "manifest 截断" to mapOf("manifest.json" to """{"format":"xjtu"""),
            "store 文件截断" to mapOf(
                "manifest.json" to MINIMAL_MANIFEST,
                "global/stores/app_settings.json" to """{"format":"xjtu-toolbox""",
            ),
            "行数组解不开" to mapOf(
                "manifest.json" to MINIMAL_MANIFEST,
                "global/stores/app_settings.json" to
                    """{"format":"xjtu-toolbox/store","version":1,"store":"app_settings","suffix":"","keys":{"dark_mode":{"t":"s","v":"dark"}}}""",
                "global/files/courses/custom_courses.json" to "{ 这不是行数组",
            ),
        )

        cases.forEach { (name, entries) ->
            val local = Prefs()
            local.of("app_settings").edit().putString("dark_mode", "light").putInt("eula_accepted_version", 4).commit()
            val before = local.snapshot()

            val root = newTempDir("xjtu-bad")
            try {
                writeEntries(root, entries)
                val outcome = importInto(local, AppArchiveUx.readArchive(root).orEmpty(), root)

                assertTrue("$name：$outcome", outcome is ArchiveImportOutcome.Failed)
                assertEquals("$name：端内键集合与值零变化", before, local.snapshot())
                assertFalse("$name：失败不记进已导入清单", ledgerOf(root).exists())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun `A7 行数组预检在写第一笔之前就停住`() {
        val local = Prefs()
        val before = local.snapshot()
        val entries = archiveOf(
            StoreSnapshot("app_settings", mapOf("default_tab" to StoreValue.S("HOME"))),
            files = listOf(ArchiveFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, "{ 坏的行数组")),
        )
        val root = newTempDir("xjtu-precheck")
        try {
            writeEntries(root, entries)
            val outcome = importInto(local, AppArchiveUx.readArchive(root).orEmpty(), root)

            assertTrue("$outcome", outcome is ArchiveImportOutcome.Failed)
            // 预检排在合并之前 ⇒ 连那条「端内没有的键」都没被写进来
            assertEquals(before, local.snapshot())
            assertNull(local.of("app_settings").getString("default_tab", null))
        } finally {
            root.deleteRecursively()
        }
    }

    // ── 「已导入」标记 + 幂等 ───────────────────────────────────────────────

    @Test
    fun `导入成功记进已导入清单 身份一致则再导一次只跳过`() {
        val local = Prefs()
        val entries = archiveOf(
            StoreSnapshot("library_favorites", mapOf("favorite_seats" to StoreValue.SetValue(listOf("A-101")))),
        )
        val root = newTempDir("xjtu-archive")
        try {
            writeEntries(root, entries)
            val first = importInto(local, AppArchiveUx.readArchive(root).orEmpty(), root)
            assertTrue("$first", first is ArchiveImportOutcome.Imported)

            val identity = AppArchiveImport.identityOf(ArchiveCodec.decodeManifest(entries.getValue("manifest.json")))
            assertEquals(listOf(identity), ledgerOf(root).readLines())
            assertFalse("档案目录里不再写标记", File(root, AppArchiveImport.MARKER_NAME).exists())

            // 端内先被改掉，再导一次同一份档案：跳过（不重写）
            local.of("library_favorites").edit().putStringSet("favorite_seats", setOf("Z-9")).commit()
            val second = importInto(local, AppArchiveUx.readArchive(root).orEmpty(), root)

            assertTrue("$second", second is ArchiveImportOutcome.AlreadyImported)
            assertEquals(setOf("Z-9"), local.of("library_favorites").getStringSet("favorite_seats", null))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `旧版本留在档案旁边的标记照样认`() {
        val entries = archiveOf(StoreSnapshot("app_settings", mapOf("default_tab" to StoreValue.S("HOME"))))
        val root = newTempDir("xjtu-legacy")
        try {
            writeEntries(root, entries)
            val identity = AppArchiveImport.identityOf(ArchiveCodec.decodeManifest(entries.getValue("manifest.json")))
            File(root, AppArchiveImport.MARKER_NAME).writeText(identity + "\n")
            val outcome = importInto(Prefs(), AppArchiveUx.readArchive(root).orEmpty(), root)
            assertTrue("$outcome", outcome is ArchiveImportOutcome.AlreadyImported)
        } finally {
            root.deleteRecursively()
        }
    }

    // ── files 层：Room 三表的行，逐行按业务身份合并 ─────────────────────────────

    @Test
    fun `Room 行族按业务身份逐行合并 新行一次事务写入 结果按族报数`() {
        val rows = """
            [{"id":3,"accountId":"B","courseName":"c","weekBits":"1","dayOfWeek":5,"startSection":3,"endSection":4,"termCode":"2026-2027-1","createdAt":3},
             {"id":1,"accountId":"A","courseName":"a","weekBits":"1","dayOfWeek":1,"startSection":1,"endSection":2,"termCode":"2026-2027-1","createdAt":1}]
        """.trimIndent()
        // 本机已有 a（id 不同），档案里的 c 是新的
        val room = RecordingRoomRows(
            local = mutableMapOf(
                RoomArchiveFamilies.CUSTOM_COURSES_REL to
                    """[{"id":7,"accountId":"A","courseName":"a","weekBits":"1","dayOfWeek":1,"startSection":1,"endSection":2,"termCode":"2026-2027-1","createdAt":1}]""",
            ),
        )
        val entries = archiveOf(files = listOf(ArchiveFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL, rows)))

        val outcome = importInto(Prefs(), entries, files = AndroidArchiveFileWriter(newTempDir("xjtu-f"), null, room), rows = room)

        val result = (outcome as ArchiveImportOutcome.Imported).result
        assertEquals(1, result.rows.single().added)
        assertEquals(1, result.rows.single().unchanged)
        assertEquals(listOf("c"), room.added.getValue(RoomArchiveFamilies.CUSTOM_COURSES_REL).map { it["courseName"].toString().trim('"') })
    }

    @Test
    fun `下载任务同一个视频签名不同也不重复导入`() {
        val room = RecordingRoomRows(
            local = mutableMapOf(RoomArchiveFamilies.DOWNLOAD_TASKS_REL to """[{"id":9,"videoUrl":"https://v.example.invalid/a.mp4?s=1","status":"completed"}]"""),
        )
        val entries = archiveOf(
            files = listOf(
                ArchiveFile(
                    "", RoomArchiveFamilies.DOWNLOAD_TASKS_REL,
                    """[{"id":1,"videoUrl":"https://v.example.invalid/a.mp4?s=2"},{"id":2,"videoUrl":"https://v.example.invalid/b.mp4"}]""",
                ),
            ),
        )

        importInto(Prefs(), entries, files = AndroidArchiveFileWriter(newTempDir("xjtu-f"), null, room), rows = room)

        assertEquals("只有 b 是新的", 1, room.added.getValue(RoomArchiveFamilies.DOWNLOAD_TASKS_REL).size)
    }

    @Test
    fun `AppArchiveImportTarget applyRowFile 与 deleteRowFile 走行写侧且拒绝非行族或带后缀路径`() {
        val prefs = Prefs()
        val room = RecordingRoomRows()
        val target = AppArchiveImportTarget(
            prefsOf = { prefs.of(it) },
            storeBackend = prefs.backend,
            files = null,
            rows = room,
        )
        assertTrue(target.supportsRowFamily(RoomArchiveFamilies.CUSTOM_COURSES_REL))
        assertFalse(target.supportsRowFamily("agent_sessions/index.json"))
        assertFalse(target.applyRowFile("_2253415556", RoomArchiveFamilies.JIAOCAI_SHELF_REL, "[]"))
        assertFalse(target.applyRowFile("", "agent_sessions/index.json", "[]"))
        assertTrue(target.applyRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, """[{"ssno":"S-1"}]"""))
        assertEquals("""[{"ssno":"S-1"}]""", room.applied[RoomArchiveFamilies.JIAOCAI_SHELF_REL])
        assertFalse(target.deleteRowFile("_2253415556", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertTrue(target.deleteRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertEquals(listOf(RoomArchiveFamilies.JIAOCAI_SHELF_REL), room.deleted)

        val noRoomTarget = AppArchiveImportTarget(
            prefsOf = { prefs.of(it) },
            storeBackend = prefs.backend,
            files = null,
            rows = null,
        )
        assertFalse(noRoomTarget.supportsRowFamily(RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertFalse(noRoomTarget.applyRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, "[]"))
        assertFalse(noRoomTarget.deleteRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
    }

    @Test
    fun `putKey 与 removeKey 在 AndroidWrittenAtStore 锁内提交并更新时间戳，提交失败不动时间戳`() {
        val backing = InMemorySharedPreferences()
        val writtenAt = mutableMapOf<String, Long>()
        var failCommit = false
        val wrapped = object : SharedPreferences by backing {
            override fun edit(): SharedPreferences.Editor {
                val inner = backing.edit()
                return object : SharedPreferences.Editor by inner {
                    override fun putString(key: String, value: String?): SharedPreferences.Editor {
                        inner.putString(key, value)
                        return this
                    }
                    override fun remove(key: String): SharedPreferences.Editor {
                        inner.remove(key)
                        return this
                    }
                    override fun commit(): Boolean {
                        assertTrue(
                            "commit 必须在 AndroidWrittenAtStore.withLock 内执行",
                            otherThreadBlockedOnWrittenAtLock(),
                        )
                        return if (failCommit) false else inner.commit()
                    }
                }
            }
        }
        val lockHeldDuringRecord = mutableListOf<Boolean>()
        val target = AppArchiveImportTarget(
            prefsOf = { wrapped },
            storeBackend = Prefs().backend,
            files = null,
            recordWrittenAt = { _, k, at ->
                // 若锁已被 putKey 持有，另一线程在此时无法进入 withLock。
                lockHeldDuringRecord += otherThreadBlockedOnWrittenAtLock()
                writtenAt[k] = at
            },
            removeWrittenAt = { _, k ->
                lockHeldDuringRecord += otherThreadBlockedOnWrittenAtLock()
                writtenAt.remove(k)
            },
        )
        target.putKey("app_settings", "theme", StoreValue.S("dark"), 100L)
        assertEquals(100L, writtenAt["theme"])
        target.putKey("app_settings", "theme", StoreValue.S("light"), null)
        assertNull(writtenAt["theme"])
        target.putKey("app_settings", "theme", StoreValue.S("dark"), 200L)
        assertTrue(target.removeKey("app_settings", "theme"))
        assertNull(writtenAt["theme"])
        assertTrue("record/remove 期间应持续持有 AndroidWrittenAtStore.withLock", lockHeldDuringRecord.all { it })

        // commit 失败时不更新也不清除时间戳
        backing.edit().putString("theme", "dark").commit()
        writtenAt["theme"] = 300L
        failCommit = true
        val failed = runCatching { target.putKey("app_settings", "theme", StoreValue.S("broken"), 400L) }.exceptionOrNull()
        assertTrue(failed is IllegalStateException)
        assertEquals(300L, writtenAt["theme"])
        assertFalse(target.removeKey("app_settings", "theme"))
        assertEquals(300L, writtenAt["theme"])
    }

    @Test
    fun `AppArchiveImportTarget 将 readFile 读到的行族快照透传为 expectedBefore 且消费一次即清空`() {
        val prefs = Prefs()
        val room = RecordingRoomRows(
            local = mutableMapOf(RoomArchiveFamilies.JIAOCAI_SHELF_REL to """[{"ssno":"S-1"}]"""),
        )
        val files = AndroidArchiveFileWriter(newTempDir("xjtu-snap"), null, room)
        val target = AppArchiveImportTarget(
            prefsOf = { prefs.of(it) },
            storeBackend = prefs.backend,
            files = files,
            rows = room,
        )
        assertEquals("""[{"ssno":"S-1"}]""", target.readFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertTrue(target.applyRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, """[{"ssno":"S-1"},{"ssno":"S-2"}]"""))
        assertEquals(listOf(true to """[{"ssno":"S-1"}]"""), room.applyExpected)

        // 未先 readFile 时不再复用旧快照
        assertTrue(target.applyRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, """[{"ssno":"S-3"}]"""))
        assertEquals(listOf(true to """[{"ssno":"S-1"}]""", false to null), room.applyExpected)

        // 空表（readFile 返回 null）也应显式传递 hasExpected=true, expectedBefore=null
        room.local.remove(RoomArchiveFamilies.JIAOCAI_SHELF_REL)
        assertNull(target.readFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertTrue(target.deleteRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL))
        assertEquals(listOf(true to null), room.deleteExpected)
    }

    private fun otherThreadBlockedOnWrittenAtLock(): Boolean {
        val entered = java.util.concurrent.CountDownLatch(1)
        val t = Thread {
            com.xjtu.toolbox.platform.AndroidWrittenAtStore.withLock {
                entered.countDown()
            }
        }.apply { isDaemon = true }
        t.start()
        return !entered.await(40, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    // ── files 层：两族真文件 ────────────────────────────────────────────────

    @Test
    fun `agent_sessions 与 schedule 两族真文件写回且不覆盖本端已有`() {
        val filesRoot = newTempDir("xjtu-files")
        val cacheRoot = newTempDir("xjtu-cache")
        try {
            val existing = File(filesRoot, "agent_sessions_2253415556/index.json")
            existing.parentFile!!.mkdirs()
            existing.writeText("""[{"id":"local"}]""")

            val writer = AndroidArchiveFileWriter(filesRoot, cacheRoot, RecordingRoomRows())
            val entries = archiveOf(
                files = listOf(
                    ArchiveFile("_2253415556", "agent_sessions/index.json", """[{"id":"archive"}]"""),
                    ArchiveFile("_2253415556", "agent_sessions/convo_1.json", """{"id":"1"}"""),
                    ArchiveFile("", "schedule/schedule_current_term.json", "\"2026-2027-1\""),
                ),
            )

            val outcome = importInto(Prefs(), entries, files = writer)

            assertEquals(ImportResult.Ok(keysWritten = 0, keysKept = 0, filesWritten = 2), (outcome as ArchiveImportOutcome.Imported).result)
            assertEquals("本端已有 ⇒ 保持不变", """[{"id":"local"}]""", existing.readText())
            assertEquals("""{"id":"1"}""", File(filesRoot, "agent_sessions_2253415556/convo_1.json").readText())
            assertEquals("\"2026-2027-1\"", File(cacheRoot, "data_cache/schedule_current_term.json").readText())
            // 原子写的临时文件不留残片
            assertFalse(File(filesRoot, "agent_sessions_2253415556/convo_1.json.tmp").exists())
            assertFalse(File(cacheRoot, "data_cache/schedule_current_term.json.tmp").exists())
        } finally {
            filesRoot.deleteRecursively()
            cacheRoot.deleteRecursively()
        }
    }

    // ── 通道发现（三种落地形态） ─────────────────────────────────────

    @Test
    fun `待导入档案的三种形态都认得出来`() {
        val outer = newTempDir("xjtu-roots")
        val empty = newTempDir("xjtu-empty")
        try {
            val self = File(outer, "self").apply { mkdirs() }
            File(self, "manifest.json").writeText(MINIMAL_MANIFEST)
            val zipRoot = File(outer, "zip").apply { mkdirs() }
            File(zipRoot, "b.zip").writeBytes(ArchiveIo.zip(mapOf("manifest.json" to MINIMAL_MANIFEST)))
            val subRoot = File(outer, "sub").apply { mkdirs() }
            File(subRoot, "dropped").apply { mkdirs() }
            File(File(subRoot, "dropped"), "manifest.json").writeText(MINIMAL_MANIFEST)

            assertEquals(listOf(self), AppArchiveUx.pendingArchiveCandidates(listOf(self)))
            assertEquals(listOf(File(zipRoot, "b.zip")), AppArchiveUx.pendingArchiveCandidates(listOf(zipRoot)))
            assertEquals(listOf(File(subRoot, "dropped")), AppArchiveUx.pendingArchiveCandidates(listOf(subRoot)))
            assertEquals(emptyList<File>(), AppArchiveUx.pendingArchiveCandidates(listOf(empty)))
            // 根与根的次序按调用方给的那一份
            assertEquals(
                listOf(self, File(zipRoot, "b.zip")),
                AppArchiveUx.pendingArchiveCandidates(listOf(self, zipRoot)),
            )
        } finally {
            outer.deleteRecursively()
            empty.deleteRecursively()
        }
    }

    // ── 夹具 ────────────────────────────────────────────────────────────────

    /** 一份真的档案（走 [StoreArchive.export]，注入固定时钟 ⇒ 逐字节可复现）。 */
    private fun archiveOf(
        vararg stores: StoreSnapshot,
        files: List<ArchiveFile> = emptyList(),
    ): Map<String, String> = StoreArchive.export(
        accounts = emptyList(),
        createdBy = "android-test",
        appVersion = "test",
        stores = stores.toList(),
        files = files,
        options = ExportOptions(now = { FIXED_NOW }),
    )

    /** 自校验 → 行数组预检 → 合并 → 标记。 */
    private fun importInto(
        prefs: Prefs,
        entries: Map<String, String>,
        archive: File = newTempDir("xjtu-archive-target"),
        files: AppArchiveFileWriter? = null,
        rows: RoomRowWriter? = null,
    ): ArchiveImportOutcome =
        AppArchiveImport.run(archive, entries, ledgerOf(archive)) {
            AppArchiveImportTarget(
                prefsOf = { name -> prefs.of(name) },
                storeBackend = prefs.backend,
                files = files,
                rows = rows,
                recordWrittenAt = { storeName, key, atMs -> prefs.recordAt(storeName, key, atMs) },
                removeWrittenAt = { storeName, key -> prefs.removeAt(storeName, key) },
            )
        }

    /** 测试用的已导入清单：跟着档案走，同一份档案两次导入共用一份。 */
    private fun ledgerOf(archive: File): File = File(archive.parentFile, archive.name + ".ledger")

    private fun writeEntries(root: File, entries: Map<String, String>) {
        entries.forEach { (rel, content) ->
            val file = File(root, rel)
            file.parentFile?.mkdirs()
            file.writeText(content)
        }
    }

    private fun idsOf(rowsJson: String): List<String> =
        RoomArchiveFamilies.customCoursesFrom(rowsJson).map { it.id.toString() }

    private fun newTempDir(prefix: String): File {
        val file = File.createTempFile(prefix, "")
        file.delete()
        file.mkdirs()
        return file
    }

    private companion object {
        const val FIXED_NOW = 1_760_000_000_000L

        /** 最小合法 `manifest.json`（`:core` 只要求 `format` + 认识的 `version`）。 */
        const val MINIMAL_MANIFEST = """{"format":"xjtu-toolbox-archive","version":1}"""
    }
}

/** 端内的那几个 store（按名字各一份 `InMemorySharedPreferences`，:app 单测里没有真 `Context`）。 */
private class Prefs {

    private val stores = mutableMapOf<String, InMemorySharedPreferences>()
    private val writtenAt = mutableMapOf<String, MutableMap<String, Long>>()

    fun of(name: String): InMemorySharedPreferences = stores.getOrPut(name) { InMemorySharedPreferences() }

    fun recordAt(storeName: String, key: String, atMs: Long) {
        writtenAt.getOrPut(storeName) { mutableMapOf() }[key] = atMs
    }

    fun removeAt(storeName: String, key: String) {
        writtenAt[storeName]?.remove(key)
    }

    fun writtenAtOf(storeName: String): Map<String, Long> = writtenAt[storeName]?.toMap().orEmpty()

    /** 读侧现状：与宿主同一个 [AndroidPrefsBackend]（`prefs.all` ⇒ 带类型的键值，旁挂时间戳）。 */
    val backend: ArchiveStoreBackend
        get() = AndroidPrefsBackend(
            prefsOf = ::of,
            namesOf = { stores.keys.sorted() },
            writtenAtOf = ::writtenAtOf,
        )

    /** 端内现状的快照。 */
    fun snapshot(): Map<String, Map<String, Any?>> =
        stores.mapValues { (_, prefs) -> prefs.all.mapValues { (_, value) -> value } }
}

/** Room 三表那一半的记账实现（真 DAO 要真 SQLite，`:app:testDebugUnitTest` 里没有） */
private class RecordingRoomRows(val local: MutableMap<String, String> = mutableMapOf()) : RoomRowWriter {

    val added = mutableMapOf<String, List<kotlinx.serialization.json.JsonObject>>()
    val applied = mutableMapOf<String, String>()
    val deleted = mutableListOf<String>()
    val applyExpected = mutableListOf<Pair<Boolean, String?>>()
    val deleteExpected = mutableListOf<Pair<Boolean, String?>>()

    override fun read(relPath: String): String? = local[relPath]

    override fun writeRows(
        relPath: String,
        add: List<kotlinx.serialization.json.JsonObject>,
        replace: List<kotlinx.serialization.json.JsonObject>,
    ): RowsUndo {
        added[relPath] = add
        return RowsUndo.Snapshot(local[relPath])
    }

    override fun undoRows(relPath: String, undo: RowsUndo): Boolean = true

    override fun applyRowFile(relPath: String, content: String): Boolean {
        applyExpected += false to null
        applied[relPath] = content
        local[relPath] = content
        return true
    }

    override fun applyRowFile(relPath: String, content: String, expectedBefore: String?): Boolean {
        applyExpected += true to expectedBefore
        applied[relPath] = content
        local[relPath] = content
        return true
    }

    override fun deleteRowFile(relPath: String): Boolean {
        deleteExpected += false to null
        deleted += relPath
        local.remove(relPath)
        return true
    }

    override fun deleteRowFile(relPath: String, expectedBefore: String?): Boolean {
        deleteExpected += true to expectedBefore
        deleted += relPath
        local.remove(relPath)
        return true
    }
}

/** `:app` 单测没有真 `Context`，把 `AndroidKeyValueStore` 的同一串调用架在 `InMemorySharedPreferences` 上。 */
private class PrefsKeyValueStore(private val prefs: SharedPreferences) : KeyValueStore {

    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String?) {
        if (value == null) prefs.edit().remove(key).commit() else prefs.edit().putString(key, value).commit()
    }

    override fun getBoolean(key: String, default: Boolean): Boolean = prefs.getBoolean(key, default)

    override fun putBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).commit()
    }

    override fun getInt(key: String, default: Int): Int = prefs.getInt(key, default)

    override fun putInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).commit()
    }

    override fun getStringSet(key: String): Set<String>? = prefs.getStringSet(key, null)?.toSet()

    override fun putStringSet(key: String, value: Set<String>) {
        prefs.edit().putStringSet(key, LinkedHashSet(value)).commit()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).commit()
    }

    override fun contains(key: String): Boolean = prefs.contains(key)

    override fun clear() {
        prefs.edit().clear().commit()
    }
}
