package com.xjtu.toolbox.archive

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 二进制通道（exportBinary / archiveSourceOfBytes / plan / apply / rollback）与 WebDAV 排除守卫。 */
class StoreArchiveBinaryTest {

    private val suffix = ArchiveFixture.SUFFIX
    private val now = ArchiveFixture.FIXED_NOW
    private val avatarRel = ArchiveBinaryPaths.CUSTOM_AVATAR_REL

    private val jpgA = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
        0x00, 0x10, 0x80.toByte(), 0xFE.toByte(), 0xFF.toByte(), 0xD9.toByte(),
    )
    private val jpgB = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(),
        0x00, 0x20, 0x99.toByte(), 0x01, 0xFF.toByte(), 0xD9.toByte(),
    )

    @Test
    fun `exportBinary 与 archiveSourceOfBytes 保留非 UTF-8 原始字节且合并 manifest files`() {
        val entries = StoreArchive.exportBinary(
            accounts = ArchiveFixture.accounts,
            createdBy = "android",
            appVersion = "1.0",
            stores = listOf(ArchiveFixture.appSettings),
            files = listOf(ArchiveFile(suffix, "agent_sessions/index.json", "[]")),
            binaryFiles = listOf(
                ArchiveBinaryFile(suffix, avatarRel, jpgA),
                ArchiveBinaryFile("", "${ArchiveBinaryPaths.THEMES_PREFIX}demo/bg.PNG", jpgB),
            ),
            now = now,
        )
        val avatarKey = ArchivePaths.filePath(suffix, avatarRel)
        assertTrue(entries.containsKey(avatarKey))
        assertEquals(jpgA.toList(), entries.getValue(avatarKey).toList())

        val source = archiveSourceOfBytes(entries)
        assertTrue(source.isBinaryFile(avatarKey))
        assertTrue(source.isBinaryFile("global/files/themes/demo/bg.PNG"))
        assertFalse(source.isBinaryFile("accounts/$suffix/files/agent_sessions/index.json"))
        assertNull(source.readFile(avatarKey))
        assertEquals(jpgA.toList(), source.readBinaryFile(avatarKey)?.toList())
        assertEquals(jpgB.toList(), source.readBinaryFile("global/files/themes/demo/bg.PNG")?.toList())

        val inspected = assertIs<ArchiveInspection.Ok>(StoreArchive.inspect(source))
        assertEquals(ARCHIVE_VERSION, inspected.manifest.version)
        assertEquals(
            listOf("agent_sessions/index.json", avatarRel, "themes/demo/bg.PNG"),
            inspected.manifest.files,
        )
    }

    @Test
    fun `ArchiveBinaryPaths 大小写不敏感后缀判定与 ArchiveBinaryFile 值相等`() {
        listOf("a.jpg", "a.JPEG", "a.png", "a.WebP", "a.GIF", "f.ttf", "f.OTF", "f.woff2").forEach {
            assertTrue(ArchiveBinaryPaths.isBinaryRelPath(it), "应识别为二进制：$it")
        }
        listOf("a.json", "a.txt", "a.properties", "noext").forEach {
            assertFalse(ArchiveBinaryPaths.isBinaryRelPath(it), "不应识别为二进制：$it")
        }
        val f1 = ArchiveBinaryFile(suffix, avatarRel, jpgA.copyOf())
        val f2 = ArchiveBinaryFile(suffix, avatarRel, jpgA.copyOf())
        val f3 = ArchiveBinaryFile(suffix, avatarRel, jpgB)
        assertEquals(f1, f2)
        assertEquals(f1.hashCode(), f2.hashCode())
        assertFalse(f1 == f3)
    }

    @Test
    fun `exportBinary 拒绝非法 suffix 与 relPath`() {
        listOf("../evil", "a/b", "a\\b", "a\u0000b").forEach { badSuffix ->
            assertFailsWith<IllegalArgumentException>("应拒绝非法 suffix：$badSuffix") {
                StoreArchive.exportBinary(
                    accounts = emptyList(),
                    createdBy = "android",
                    appVersion = "1.0",
                    stores = emptyList(),
                    binaryFiles = listOf(ArchiveBinaryFile(badSuffix, avatarRel, jpgA)),
                    now = now,
                )
            }
        }
        listOf("../evil.jpg", "/abs.jpg", "a\\b.jpg", "C:/a.jpg", "").forEach { badRel ->
            assertFailsWith<IllegalArgumentException>("应拒绝非法 relPath：$badRel") {
                StoreArchive.exportBinary(
                    accounts = emptyList(),
                    createdBy = "android",
                    appVersion = "1.0",
                    stores = emptyList(),
                    binaryFiles = listOf(ArchiveBinaryFile("", badRel, jpgA)),
                    now = now,
                )
            }
        }
    }

    @Test
    fun `MERGE 新增二进制且本端已有不动，MIRROR 覆盖并支持字节相同跳过`() {
        val source = archiveSourceOfBytes(
            StoreArchive.exportBinary(
                accounts = ArchiveFixture.accounts,
                createdBy = "android",
                appVersion = "1.0",
                stores = emptyList(),
                binaryFiles = listOf(ArchiveBinaryFile(suffix, avatarRel, jpgA)),
                now = now,
            )
        )

        val emptyTarget = BinaryMemoryTarget()
        val addPlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(source, emptyTarget, ArchiveImportMode.MERGE))
        assertEquals(1, addPlan.plan.diff.filesAdded)
        assertEquals(0, addPlan.plan.diff.filesOverwritten)
        val addRes = assertIs<ImportResult.Ok>(StoreArchive.apply(addPlan.plan, emptyTarget))
        assertEquals(1, addRes.filesWritten)
        assertEquals(jpgA.toList(), emptyTarget.binary(suffix, avatarRel)?.toList())

        val existingTarget = BinaryMemoryTarget().apply { seedBinary(suffix, avatarRel, jpgB) }
        val mergePlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(source, existingTarget, ArchiveImportMode.MERGE))
        assertEquals(0, mergePlan.plan.diff.filesWritten)
        assertEquals(1, mergePlan.plan.diff.filesUnchanged)
        StoreArchive.apply(mergePlan.plan, existingTarget)
        assertEquals(jpgB.toList(), existingTarget.binary(suffix, avatarRel)?.toList())

        val mirrorPlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(source, existingTarget, ArchiveImportMode.MIRROR))
        assertEquals(1, mirrorPlan.plan.diff.filesOverwritten)
        StoreArchive.apply(mirrorPlan.plan, existingTarget)
        assertEquals(jpgA.toList(), existingTarget.binary(suffix, avatarRel)?.toList())

        val samePlan = assertIs<ArchivePlanOutcome.Ok>(StoreArchive.plan(source, existingTarget, ArchiveImportMode.MIRROR))
        assertEquals(0, samePlan.plan.diff.filesWritten)
        assertEquals(1, samePlan.plan.diff.filesUnchanged)
    }

    @Test
    fun `MIRROR 中途失败回滚恢复旧二进制字节`() {
        val target = BinaryMemoryTarget(failWriteAt = 3).apply {
            seedBinary(suffix, avatarRel, jpgB)
        }
        val source = archiveSourceOfBytes(
            StoreArchive.exportBinary(
                accounts = ArchiveFixture.accounts,
                createdBy = "android",
                appVersion = "1.0",
                stores = listOf(StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark")))),
                files = listOf(ArchiveFile(suffix, "z_fail/last.json", "{}")),
                binaryFiles = listOf(ArchiveBinaryFile(suffix, avatarRel, jpgA)),
                now = now,
            )
        )
        val failed = assertIs<ImportResult.Failed>(StoreArchive.import(source, target, ArchiveImportMode.MIRROR))
        assertTrue(failed.reason.contains("已撤回这次导入写下的所有内容"))
        assertEquals(jpgB.toList(), target.binary(suffix, avatarRel)?.toList())
        assertNull(target.store("app_settings"))
    }

    @Test
    fun `exportBinary 默认与 includeCredentials 均排除 WebDAV store`() {
        val stores = listOf(
            StoreSnapshot(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, mapOf("token" to StoreValue.S("dummy-value"))),
            StoreSnapshot(ArchiveRegistry.WEBDAV_SYNC_STORE, mapOf("cursor" to StoreValue.S("c1"))),
            ArchiveFixture.appSettings,
        )
        listOf(false, true).forEach { includeCred ->
            val entries = StoreArchive.exportBinary(
                accounts = ArchiveFixture.accounts,
                createdBy = "desktop-linux",
                appVersion = "1.0",
                stores = stores,
                binaryFiles = listOf(ArchiveBinaryFile(suffix, avatarRel, jpgA)),
                options = ExportOptions(includeCredentials = includeCred, now = { now }),
            )
            assertTrue(entries.keys.none { it.contains("webdav_credentials") || it.contains("webdav_sync") })
            val manifest = ArchiveCodec.decodeManifest(entries.getValue("manifest.json").decodeToString())
            assertTrue(manifest.redacted.none { it.contains("webdav_") })
            assertTrue(entries.containsKey("global/stores/app_settings.json"))
        }
    }

    private class BinaryMemoryTarget(
        private val failWriteAt: Int? = null,
    ) : ArchiveImportTarget {
        private val stores = linkedMapOf<String, StoreSnapshot>()
        private val files = linkedMapOf<Pair<String, String>, String>()
        private val binaries = linkedMapOf<Pair<String, String>, ByteArray>()
        private var writes = 0

        private fun tick() {
            writes++
            if (failWriteAt != null && writes == failWriteAt) throw IllegalStateException("模拟失败")
        }

        override fun readStore(rawName: String): StoreSnapshot? = stores[rawName]

        override fun putKey(rawName: String, key: String, value: StoreValue, at: Long?) {
            tick()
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
            val old = stores[rawName] ?: return false
            if (!old.keys.containsKey(key)) return false
            val nextKeys = old.keys - key
            if (nextKeys.isEmpty()) stores.remove(rawName)
            else stores[rawName] = StoreSnapshot(rawName, nextKeys, old.writtenAt - key)
            return true
        }

        override fun readFile(suffix: String, relPath: String): String? = files[suffix to relPath]

        override fun putFile(suffix: String, relPath: String, content: String) {
            tick()
            files[suffix to relPath] = content
        }

        override fun binaryFileRelPath(relPath: String): String? = relPath

        override fun readBinaryFile(suffix: String, relPath: String): ByteArray? = binaries[suffix to relPath]

        override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) {
            tick()
            binaries[suffix to relPath] = bytes.copyOf()
        }

        override fun removeFile(suffix: String, relPath: String): Boolean =
            binaries.remove(suffix to relPath) != null || files.remove(suffix to relPath) != null

        fun seedBinary(suffix: String, relPath: String, bytes: ByteArray) {
            binaries[suffix to relPath] = bytes.copyOf()
        }

        fun binary(suffix: String, relPath: String): ByteArray? = binaries[suffix to relPath]

        fun store(rawName: String): StoreSnapshot? = stores[rawName]
    }
}
