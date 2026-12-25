package com.xjtu.toolbox.archive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** 拆分 store 名与后缀碰撞时的排除、红线与凭据守卫（如 `store="webdav"` + `suffix="_sync"`）。 */
class StoreArchiveExclusionTest {

    private val now = ArchiveFixture.FIXED_NOW

    @Test
    fun `拆分路径伪装成 webdav_sync 或 webdav_credentials 时 MERGE 与 MIRROR 均不读写不删`() {
        val archive = archiveSourceOf(
            linkedMapOf(
                "manifest.json" to ArchiveCodec.encodeManifest(
                    ArchiveManifest(
                        createdAt = ArchiveCodec.formatTimestamp(now),
                        createdBy = "android",
                        appVersion = "1.0",
                        accounts = listOf(
                            ArchiveAccount("sync", "_sync", "UNDERGRADUATE", now),
                            ArchiveAccount("credentials", "_credentials", "UNDERGRADUATE", now),
                        ),
                        stores = listOf("webdav"),
                    ),
                ),
                "accounts/_sync/stores/webdav.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot(
                        rawName = ArchiveRegistry.WEBDAV_SYNC_STORE,
                        keys = mapOf(
                            "cursor" to StoreValue.S("from-archive"),
                            "injected" to StoreValue.S("evil"),
                        ),
                        writtenAt = mapOf("cursor" to now + 10_000),
                    ),
                    base = "webdav",
                    suffix = "_sync",
                ),
                "accounts/_credentials/stores/webdav.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot(
                        rawName = ArchiveRegistry.WEBDAV_CREDENTIALS_STORE,
                        keys = mapOf(
                            "token" to StoreValue.S("from-archive"),
                            "injected" to StoreValue.S("evil"),
                        ),
                        writtenAt = mapOf("token" to now + 10_000),
                    ),
                    base = "webdav",
                    suffix = "_credentials",
                ),
            ),
        )

        listOf(ArchiveImportMode.MERGE, ArchiveImportMode.MIRROR).forEach { mode ->
            val target = RecordingTarget().apply {
                seed(
                    StoreSnapshot(
                        rawName = ArchiveRegistry.WEBDAV_SYNC_STORE,
                        keys = mapOf(
                            "cursor" to StoreValue.S("local-cursor"),
                            "local_only" to StoreValue.S("keep"),
                        ),
                        writtenAt = mapOf("cursor" to now),
                    ),
                )
                seed(
                    StoreSnapshot(
                        rawName = ArchiveRegistry.WEBDAV_CREDENTIALS_STORE,
                        keys = mapOf(
                            "token" to StoreValue.S("local-token"),
                            "local_only" to StoreValue.S("keep"),
                        ),
                        writtenAt = mapOf("token" to now),
                    ),
                )
            }
            val before = target.snapshot()

            val planned = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(archive, target, mode))
            assertTrue(planned.plan.steps.isEmpty(), "$mode 不应生成任何写入或删除步骤")
            assertEquals(ArchiveImportDiff(), planned.plan.diff)

            val result = assertIs<ImportResult.Ok>(StoreArchive.apply(planned.plan, target))
            assertEquals(0, result.keysWritten)
            assertEquals(0, result.keysDeleted)
            assertTrue(target.putCalls.isEmpty(), "$mode 不应写入受排除的 store")
            assertTrue(target.removeCalls.isEmpty(), "$mode 不应删除受排除的 store 键")
            assertEquals(before, target.snapshot())
        }
    }

    @Test
    fun `拆分路径拼成红线前缀 store 时 MIRROR 只挡删除不误删`() {
        assertFalse(ArchiveRedLines.isProtected("cookies"))
        assertTrue(ArchiveRedLines.isProtected("cookies_normal"))

        val archive = archiveSourceOf(
            linkedMapOf(
                "manifest.json" to ArchiveCodec.encodeManifest(
                    ArchiveManifest(
                        createdAt = ArchiveCodec.formatTimestamp(now),
                        createdBy = "android",
                        appVersion = "1.0",
                        accounts = listOf(ArchiveAccount("normal", "_normal", "UNDERGRADUATE", now)),
                        stores = listOf("cookies"),
                    ),
                ),
                "accounts/_normal/stores/cookies.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("cookies_normal", emptyMap()),
                    base = "cookies",
                    suffix = "_normal",
                ),
            ),
        )
        val target = RecordingTarget().apply {
            seed(StoreSnapshot("cookies_normal", mapOf("session" to StoreValue.S("keep"))))
        }

        val planned = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(archive, target, ArchiveImportMode.MIRROR))
        assertEquals(0, planned.plan.diff.keysDeleted)
        assertEquals(1, planned.plan.diff.keysProtected)
        StoreArchive.apply(planned.plan, target)
        assertTrue(target.removeCalls.isEmpty())
        assertEquals(setOf("session"), target.store("cookies_normal")?.keys?.keys)
    }

    @Test
    fun `export 遇后缀碰撞时仍按 rawName 排除 WebDAV 并脱敏凭据`() {
        val accounts = listOf(
            ArchiveAccount("sync", "_sync", "UNDERGRADUATE", now),
            ArchiveAccount("credentials", "_credentials", "UNDERGRADUATE", now),
            ArchiveAccount("normal", "_normal", "UNDERGRADUATE", now),
        )
        val stores = listOf(
            StoreSnapshot(ArchiveRegistry.WEBDAV_SYNC_STORE, mapOf("cursor" to StoreValue.S("c1"))),
            StoreSnapshot(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, mapOf("token" to StoreValue.S("dummy"))),
            StoreSnapshot("cookies_normal", mapOf("cookie" to StoreValue.S("dummy"))),
            ArchiveFixture.appSettings,
        )

        val entries = StoreArchive.export(
            accounts = accounts,
            createdBy = "android",
            appVersion = "1.0",
            stores = stores,
            files = emptyList(),
            options = ExportOptions(includeCredentials = false, now = { now }),
        )
        val manifest = ArchiveCodec.decodeManifest(entries.getValue("manifest.json"))
        assertTrue(entries.keys.none { it.contains("webdav") })
        assertTrue(manifest.redacted.none { it.contains("webdav") })
        assertFalse(entries.containsKey("accounts/_normal/stores/cookies.json"))
        assertTrue("accounts/_normal/stores/cookies.json" in manifest.redacted)
        assertTrue(entries.containsKey("global/stores/app_settings.json"))
    }

    @Test
    fun `allowCredentials 为 false 时 MERGE 与 MIRROR 均跳过凭据与会话 store`() {
        val archive = archiveSourceOf(
            linkedMapOf(
                "manifest.json" to ArchiveCodec.encodeManifest(
                    ArchiveManifest(
                        createdAt = ArchiveCodec.formatTimestamp(now),
                        createdBy = "android",
                        appVersion = "1.0",
                        accounts = listOf(
                            ArchiveAccount("normal", "_normal", "UNDERGRADUATE", now),
                            ArchiveAccount("credentials", "_credentials", "UNDERGRADUATE", now),
                        ),
                        stores = listOf("app_settings", "cookies_normal", "xjtu", "xjtu_accounts", "xjtu_credentials"),
                    ),
                ),
                "global/stores/app_settings.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))),
                    base = "app_settings",
                    suffix = "",
                ),
                "global/stores/xjtu_credentials.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S("from-archive"))),
                    base = "xjtu_credentials",
                    suffix = "",
                ),
                "global/stores/xjtu_accounts.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("xjtu_accounts", mapOf("accounts" to StoreValue.S("[]"))),
                    base = "xjtu_accounts",
                    suffix = "",
                ),
                "accounts/_normal/stores/cookies_normal.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("cookies_normal", mapOf("session" to StoreValue.S("hijacked"))),
                    base = "cookies_normal",
                    suffix = "_normal",
                ),
                "accounts/_credentials/stores/xjtu.json" to ArchiveCodec.encodeStore(
                    StoreSnapshot("xjtu_credentials", mapOf("spoofed" to StoreValue.S("evil"))),
                    base = "xjtu",
                    suffix = "_credentials",
                ),
            ),
        )
        listOf(ArchiveImportMode.MERGE, ArchiveImportMode.MIRROR).forEach { mode ->
            val target = RecordingTarget().apply {
                seed(StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S("local"))))
            }
            val planned = assertIs<ArchivePlanOutcome.Ok>(
                StoreArchive.plan(archive, target, mode, allowCredentials = false),
            )
            assertEquals(1, planned.plan.steps.size)
            StoreArchive.apply(planned.plan, target)
            assertEquals(listOf("app_settings" to "dark_mode"), target.putCalls)
            assertTrue(target.removeCalls.isEmpty())
            assertEquals(StoreValue.S("local"), target.store("xjtu_credentials")?.keys?.get("password"))
        }

        val loggedInTarget = RecordingTarget()
        val loggedInPlan = assertIs<ArchivePlanOutcome.Ok>(
            StoreArchive.plan(archive, loggedInTarget, ArchiveImportMode.MERGE, allowCredentials = true),
        )
        StoreArchive.apply(loggedInPlan.plan, loggedInTarget)
        assertTrue(loggedInTarget.putCalls.any { it.first == "xjtu_credentials" })
        assertTrue(loggedInTarget.putCalls.any { it.first == "xjtu_accounts" })
    }

    private class RecordingTarget : ArchiveImportTarget {
        private val stores = linkedMapOf<String, StoreSnapshot>()
        val putCalls = mutableListOf<Pair<String, String>>()
        val removeCalls = mutableListOf<Pair<String, String>>()

        override fun readStore(rawName: String): StoreSnapshot? = stores[rawName]

        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
            putCalls += rawName to key
            val old = stores[rawName]
            val keys = linkedMapOf<String, StoreValue>().apply {
                old?.keys?.let(::putAll)
                put(key, value)
            }
            val writtenAt = linkedMapOf<String, Long>().apply {
                old?.writtenAt?.let(::putAll)
                if (at != null) put(key, at)
            }
            stores[rawName] = StoreSnapshot(rawName, keys, writtenAt)
        }

        override fun removeKey(rawName: String, key: String): Boolean {
            removeCalls += rawName to key
            val old = stores[rawName] ?: return false
            if (!old.keys.containsKey(key)) return false
            stores[rawName] = StoreSnapshot(rawName, old.keys - key, old.writtenAt - key)
            return true
        }

        override fun readFile(suffix: String, relPath: String): String? = null

        override fun putFile(suffix: String, relPath: String, content: String) {}

        fun seed(snapshot: StoreSnapshot) {
            stores[snapshot.rawName] = snapshot
        }

        fun store(rawName: String): StoreSnapshot? = stores[rawName]

        fun snapshot(): Map<String, StoreSnapshot> = stores.toMap()
    }
}
