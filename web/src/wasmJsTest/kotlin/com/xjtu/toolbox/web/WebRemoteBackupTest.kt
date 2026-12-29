package com.xjtu.toolbox.web

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest

import com.xjtu.toolbox.archive.ArchiveAccount
import com.xjtu.toolbox.archive.ArchiveBinaryFile
import com.xjtu.toolbox.archive.ArchiveBinaryPaths
import com.xjtu.toolbox.archive.ArchiveFile
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.archive.ArchiveScoreReport
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.StoreArchive
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.archive.StoreValue
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

/** 网页端 WebDAV 纯 Kotlin ZIP32 编码、内存凭据与默认导出排除单测。 */
class WebRemoteBackupTest {

    @BeforeTest
    fun pinZhLocale() = AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)

    @AfterTest
    fun clearLocale() = AppLocale.overrideForTest(null)

    @Test
    fun `zipBytes 确定性输出并可通过 BoundedZip CRC32 校验`() {
        val entries = linkedMapOf(
            "manifest.json" to """{"format":"xjtu-toolbox-archive","version":1}""".encodeToByteArray(),
            "global/stores/app_settings.json" to """{"dark":"1"}""".encodeToByteArray(),
            "bin/sample.bin" to byteArrayOf(0x00, 0x01, 0x7F, 0x80.toByte(), 0xFF.toByte()),
        )
        val first = WebArchiveIo.zipBytes(entries)
        val second = WebArchiveIo.zipBytes(entries)
        assertContentEquals(first, second, "固定 mtime=0 的 STORE ZIP 应字节确定")

        val zip = BoundedZip(first, maxEntries = 10, maxEntryBytes = 4096, codec = CrcOnlyCodec)
        assertEquals(entries.keys.toList(), zip.names)
        entries.forEach { (name, expected) ->
            val buf = ByteArray(zip.size(name))
            var pos = 0
            zip.read(name) { chunk, count ->
                chunk.copyInto(buf, pos, 0, count)
                pos += count
            }
            assertContentEquals(expected, buf, "条目内容应逐字节一致：$name")
        }
    }

    @Test
    fun `zipBytes 与 decodeUnzipPayload 拒绝路径穿越`() {
        listOf("../evil.txt", "/abs.txt", "a\\b.txt", "bad\u0000name").forEach { bad ->
            assertFailsWith<IllegalArgumentException> {
                WebArchiveIo.zipBytes(mapOf(bad to byteArrayOf(1)))
            }
            val escaped = bad.replace("\\", "\\\\").replace("\u0000", "\\u0000")
            val payload = """{"entries":{"$escaped":"AQ"}}"""
            assertTrue(WebArchiveIo.decodeUnzipPayload(payload).isFailure, "应拒绝非法条目：$bad")
        }
        val okPayload = """{"entries":{"ok.txt":"${base64UrlEncode("hi".encodeToByteArray())}"}}"""
        val decoded = WebArchiveIo.decodeUnzipPayload(okPayload).getOrThrow()
        assertContentEquals("hi".encodeToByteArray(), decoded.getValue("ok.txt"))
    }

    @Test
    fun `unzipBytes 拒绝载荷被篡改且未更新中央目录 CRC32 的 STORE 条目`() = runTest {
        val original = """{"dark_mode":"dark"}""".encodeToByteArray()
        val zip = WebArchiveIo.zipBytes(mapOf("global/stores/app_settings.json" to original)).copyOf()
        val nameLen = readU16Le(zip, 26)
        val extraLen = readU16Le(zip, 28)
        val dataAt = 30 + nameLen + extraLen
        zip[dataAt] = (zip[dataAt].toInt() xor 0x01).toByte()

        val result = WebArchiveIo.unzipBytes(zip)
        assertTrue(result.isFailure, "载荷与中央目录 CRC32 不一致时应拒绝整个压缩包")
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("CRC32"))
    }

    @Test
    fun `unzipBytes 拒绝中央目录声明解压长度不匹配的条目`() = runTest {
        val original = """{"dark_mode":"dark"}""".encodeToByteArray()
        val zip = WebArchiveIo.zipBytes(mapOf("global/stores/app_settings.json" to original)).copyOf()
        val cdOffset = findCdOffset(zip)
        writeU32Le(zip, cdOffset + 24, original.size + 1)

        val result = WebArchiveIo.unzipBytes(zip)
        assertTrue(result.isFailure, "声明解压长度与实际解码字节数不一致时应拒绝整个压缩包")
        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("长度"))
    }

    @Test
    fun `unzipBytes 正常校验带数据描述符的 DEFLATE 条目`() = runTest {
        val payload = "hello-webdav-deflate".encodeToByteArray()
        val zip = buildDeflateDataDescriptorZip("manifest.json", payload)

        val decoded = WebArchiveIo.unzipBytes(zip).getOrThrow()
        assertContentEquals(payload, decoded.getValue("manifest.json"))
    }

    @Test
    fun `planZipBytes 跳过不支持的 Android 二进制文件并计入 filesSkipped`() = runTest {
        val settingsStore = keyValueStore(SettingsStore.APP_SETTINGS_FILE)
        val scoreStore = keyValueStore(ArchiveScoreReport.WEB_STORE)
        settingsStore.clear()
        scoreStore.clear()
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        try {
            val avatarPath = "accounts/_2253415556/files/${ArchiveBinaryPaths.CUSTOM_AVATAR_REL}"
            val archiveBytes = StoreArchive.exportBinary(
                accounts = listOf(
                    ArchiveAccount(
                        accountId = "2253415556",
                        suffix = "_2253415556",
                        accountType = "student",
                        lastUsedAt = 1_760_000_000_000L,
                    ),
                ),
                createdBy = "android",
                appVersion = "5.1.1",
                stores = listOf(StoreSnapshot(SettingsStore.APP_SETTINGS_FILE, mapOf("dark_mode" to StoreValue.S("dark")))),
                files = listOf(ArchiveFile("", ArchiveScoreReport.CANONICAL_REL, """{"at":1760000000000,"grades":[]}""")),
                binaryFiles = listOf(
                    ArchiveBinaryFile(
                        suffix = "_2253415556",
                        relPath = ArchiveBinaryPaths.CUSTOM_AVATAR_REL,
                        bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x00, 0x10),
                    ),
                ),
                now = 1_760_000_000_000L,
            )
            assertTrue(avatarPath in archiveBytes)
            val zip = WebArchiveIo.zipBytes(archiveBytes)

            var avatarWritten = false
            val baseTarget = WebArchiveImportTarget()
            val recordingTarget = object : ArchiveImportTarget by baseTarget {
                override fun binaryFileRelPath(relPath: String): String = relPath
                override fun putBinaryFile(suffix: String, relPath: String, bytes: ByteArray) {
                    avatarWritten = true
                }
                override fun putFile(suffix: String, relPath: String, content: String) {
                    if (relPath == ArchiveBinaryPaths.CUSTOM_AVATAR_REL) avatarWritten = true
                    else baseTarget.putFile(suffix, relPath, content)
                }
            }

            val outcome = assertIs<ArchivePlanOutcome.Ok>(WebArchiveHost.planZipBytes(zip, target = recordingTarget))
            assertEquals(1, outcome.plan.diff.keysAdded)
            assertEquals(1, outcome.plan.diff.filesAdded)
            assertTrue(outcome.plan.diff.filesSkipped >= 1, "应上报被跳过的二进制条目数")
            assertEquals(1, outcome.plan.diff.filesSkipped)
            assertTrue("1 条在本机用不上，会跳过" in outcome.plan.summary, outcome.plan.summary)

            val applied = assertIs<ImportResult.Ok>(WebArchiveHost.applyPlan(outcome.plan, target = recordingTarget))
            assertFalse(avatarWritten, "不支持的二进制文件绝不能写入")
            assertEquals(1, applied.filesSkipped)
            assertEquals("dark", settingsStore.getString("dark_mode"))
            assertEquals("""{"at":1760000000000,"grades":[]}""", scoreStore.getString(ArchiveScoreReport.WEB_KEY))
        } finally {
            AppLocale.overrideForTest(null)
            settingsStore.clear()
            scoreStore.clear()
        }
    }

    @Test
    fun `网页端远端宿主凭据仅存内存且不持久化到 localStorage`() {
        val credLs = keyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE)
        val syncLs = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE)
        credLs.clear()
        syncLs.clear()
        try {
            val memCred = InMemoryKeyValueStore()
            val host = WebArchiveHost.createWebRemoteBackupHost(configStore = syncLs, credentialStore = memCred)
            assertFalse(host.persistCredentialsSupported)
            val notice = host.platformNotice.orEmpty()
            assertTrue("CORS" in notice && "HTTPS" in notice && "Mixed Content" in notice && "serve" in notice)

            memCred.putString("password", "fake-web-dav-pass-1111")
            assertEquals("fake-web-dav-pass-1111", memCred.getString("password"))
            assertNull(credLs.getString("password"), "密码绝不能写入 localStorage")

            val zip = WebArchiveHost.exportArchiveZipBytes(now = { 1_760_000_000_000L })
            val parsed = BoundedZip(zip, maxEntries = 200, maxEntryBytes = 1024 * 1024, codec = CrcOnlyCodec)
            assertTrue(parsed.names.none { ArchiveRegistry.WEBDAV_CREDENTIALS_STORE in it })
            assertTrue(parsed.names.none { ArchiveRegistry.WEBDAV_SYNC_STORE in it })
        } finally {
            credLs.clear()
            syncLs.clear()
        }
    }

    private fun readU16Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun readU32Le(bytes: ByteArray, offset: Int): Int =
        readU16Le(bytes, offset) or (readU16Le(bytes, offset + 2) shl 16)

    private fun writeU32Le(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = value.toByte()
        bytes[offset + 1] = (value ushr 8).toByte()
        bytes[offset + 2] = (value ushr 16).toByte()
        bytes[offset + 3] = (value ushr 24).toByte()
    }

    private fun findCdOffset(zip: ByteArray): Int {
        for (i in zip.size - 22 downTo 0) {
            if (readU32Le(zip, i) == 0x06054b50) return readU32Le(zip, i + 16)
        }
        error("EOCD not found")
    }

    private fun buildDeflateDataDescriptorZip(name: String, payload: ByteArray): ByteArray {
        val nameBytes = name.encodeToByteArray()
        val deflated = ByteArray(5 + payload.size)
        deflated[0] = 0x01
        deflated[1] = payload.size.toByte()
        deflated[2] = (payload.size ushr 8).toByte()
        val nlen = payload.size.inv() and 0xFFFF
        deflated[3] = nlen.toByte()
        deflated[4] = (nlen ushr 8).toByte()
        payload.copyInto(deflated, 5)
        val crc = CrcOnlyCodec.crc32(0u, payload, payload.size).toInt()
        val out = mutableListOf<Byte>()
        fun u16(v: Int) { out += v.toByte(); out += (v ushr 8).toByte() }
        fun u32(v: Int) { u16(v); u16(v ushr 16) }
        fun bytes(b: ByteArray) { b.forEach { out += it } }

        u32(0x04034b50); u16(20); u16(0x0808); u16(8); u16(0); u16(0x0021)
        u32(0); u32(0); u32(0); u16(nameBytes.size); u16(0)
        bytes(nameBytes)
        bytes(deflated)
        u32(0x08074b50); u32(crc); u32(deflated.size); u32(payload.size)

        val cdOffset = out.size
        u32(0x02014b50); u16(20); u16(20); u16(0x0808); u16(8); u16(0); u16(0x0021)
        u32(crc); u32(deflated.size); u32(payload.size); u16(nameBytes.size)
        u16(0); u16(0); u16(0); u16(0); u32(0); u32(0)
        bytes(nameBytes)

        val cdSize = out.size - cdOffset
        u32(0x06054b50); u16(0); u16(0); u16(1); u16(1); u32(cdSize); u32(cdOffset); u16(0)
        return out.toByteArray()
    }

    @OptIn(ExperimentalUnsignedTypes::class)
    private object CrcOnlyCodec : BoundedZip.Codec {
        private val table = UIntArray(256) { i ->
            var c = i.toUInt()
            repeat(8) { c = if (c and 1u != 0u) 0xEDB88320u xor (c shr 1) else c shr 1 }
            c
        }

        override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
            error("STORE ZIP 不应调用 inflateRaw")
        }

        override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt {
            var c = previous xor 0xFFFFFFFFu
            for (i in 0 until count) {
                val idx = ((c xor chunk[i].toUInt()) and 0xFFu).toInt()
                c = table[idx] xor (c shr 8)
            }
            return c xor 0xFFFFFFFFu
        }
    }
}
