package com.xjtu.toolbox.archive

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

/** [ArchiveIo] 的边界：路径穿越、zip bomb、条目数上限、可复现导出（Issue #594；Android 与桌面共用这一份）。 */
class ArchiveIoJvmTest {

    @Test
    fun `writeDirectory 拒绝越界相对路径`() {
        val sandbox = Files.createTempDirectory("archive-io").toFile()
        try {
            val escaped = File(sandbox, "escaped.txt")
            listOf("../escaped.txt", "./a.json", "a\\b.json", "/abs.json", "a\u0000b.json").forEach { bad ->
                assertFailsWith<IllegalArgumentException>("应拒绝写目录：$bad") {
                    ArchiveIo.writeDirectory(mapOf(bad to "pwned"), File(sandbox, "archive"))
                }
            }
            assertFalse(escaped.exists())
        } finally {
            sandbox.deleteRecursively()
        }
    }

    @Test
    fun `目录与 zip 往返无损，zip 字节可复现`() {
        val archive = linkedMapOf("manifest.json" to "{}", "global/stores/app.json" to "{\"a\":1}")
        val sandbox = Files.createTempDirectory("archive-io").toFile()
        try {
            ArchiveIo.writeDirectory(archive, sandbox)
            assertEquals(archive, ArchiveIo.readDirectory(sandbox))
        } finally {
            sandbox.deleteRecursively()
        }
        val zip = ArchiveIo.zip(archive)
        assertEquals(archive, ArchiveIo.unzip(zip))
        assertEquals(zip.toList(), ArchiveIo.zip(archive).toList(), "条目时间固定，两次导出字节一样")
    }

    @Test
    fun `unzip 强制条目数上限、总字节上限与合法路径校验`() {
        // 正常 zip 往返
        val normal = mapOf("manifest.json" to "{}", "global/stores/app.json" to "{}")
        assertEquals(normal, ArchiveIo.unzip(ArchiveIo.zip(normal)))

        // 条目数上限
        val many = (1..10).associate { "global/files/agent_sessions/f$it.json" to "{}" }
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzip(ArchiveIo.zip(many), maxEntries = 5)
        }

        // 高压缩比 zip bomb 触发总字节上限
        val bombZip = buildCompressedZip("global/files/agent_sessions/bomb.json", ByteArray(512 * 1024))
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzip(bombZip, maxTotalBytes = 64 * 1024)
        }

        // 含路径穿越的 zip 条目被拒绝
        val traversalZip = buildCompressedZip("../../evil.txt", "pwned".toByteArray())
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzip(traversalZip)
        }

        // 正常空目录项跳过不影响同包文件
        val withEmptyDir = buildMultiEntryZip(listOf("global/" to ByteArray(0), "manifest.json" to "{}".toByteArray()))
        assertEquals(mapOf("manifest.json" to "{}"), ArchiveIo.unzip(withEmptyDir))

        // 空目录项也计入 maxEntries，超限拒绝
        val manyDirs = buildMultiEntryZip((1..6).map { "dir$it/" to ByteArray(0) })
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzip(manyDirs, maxEntries = 5)
        }

        // 携带超限压缩数据的恶意目录条目触发总字节上限
        val dirBombZip = buildCompressedZip("payload/", ByteArray(512 * 1024))
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzip(dirBombZip, maxTotalBytes = 64 * 1024)
        }
    }

    @Test
    fun `zipBytes 与目录字节 API 保留任意非 UTF-8 字节并执行安全校验`() {
        val rawJpeg = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(),
            0x00, 0x80.toByte(), 0x81.toByte(), 0xFE.toByte(), 0xFF.toByte(), 0xD9.toByte(),
        )
        val archive = linkedMapOf(
            "manifest.json" to "{}".toByteArray(Charsets.UTF_8),
            "accounts/_2253415556/files/profile/avatar_custom.jpg" to rawJpeg,
        )
        val zip1 = ArchiveIo.zipBytes(archive)
        val zip2 = ArchiveIo.zipBytes(archive)
        assertEquals(zip1.toList(), zip2.toList(), "zipBytes 输出应字节稳定")
        val unzipped = ArchiveIo.unzipBytes(zip1)
        assertEquals(archive.keys, unzipped.keys)
        assertEquals(rawJpeg.toList(), unzipped.getValue("accounts/_2253415556/files/profile/avatar_custom.jpg").toList())

        val sandbox = Files.createTempDirectory("archive-io-bytes").toFile()
        try {
            ArchiveIo.writeDirectoryBytes(sandbox, archive)
            val fromDir = ArchiveIo.readDirectoryBytes(sandbox)
            assertEquals(archive.keys, fromDir.keys)
            assertEquals(rawJpeg.toList(), fromDir.getValue("accounts/_2253415556/files/profile/avatar_custom.jpg").toList())
            assertFailsWith<IllegalArgumentException> {
                ArchiveIo.writeDirectoryBytes(sandbox, mapOf("../escape.jpg" to rawJpeg))
            }
        } finally {
            sandbox.deleteRecursively()
        }

        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.zipBytes(mapOf("../escape.jpg" to rawJpeg))
        }
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzipBytes(zip1, maxEntries = 1)
        }
        val bombZip = buildCompressedZip("global/files/themes/t1/font.woff2", ByteArray(256 * 1024))
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzipBytes(bombZip, maxTotalBytes = 32 * 1024)
        }
        val traversalZip = buildCompressedZip("../evil.jpg", rawJpeg)
        assertFailsWith<IllegalArgumentException> {
            ArchiveIo.unzipBytes(traversalZip)
        }
    }

    private fun buildCompressedZip(entryName: String, payload: ByteArray): ByteArray =
        buildMultiEntryZip(listOf(entryName to payload))

    private fun buildMultiEntryZip(entries: List<Pair<String, ByteArray>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { zos ->
            zos.setLevel(Deflater.BEST_COMPRESSION)
            entries.forEach { (entryName, payload) ->
                zos.putNextEntry(ZipEntry(entryName))
                if (payload.isNotEmpty()) zos.write(payload)
                zos.closeEntry()
            }
        }
        return bos.toByteArray()
    }
}
