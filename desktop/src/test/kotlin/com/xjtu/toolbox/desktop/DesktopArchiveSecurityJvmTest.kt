package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.archive.ArchiveStoreBackend
import com.xjtu.toolbox.archive.StoreSnapshot
import com.xjtu.toolbox.desktop.archive.DesktopArchiveImportTarget
import com.xjtu.toolbox.desktop.archive.DesktopArchiveIo
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 桌面端存档导入路径边界校验与 zip 解压上限单测（Issue #594）。 */
class DesktopArchiveSecurityJvmTest {

    private lateinit var sandbox: File
    private lateinit var dataRoot: File

    private val emptyStoreBackend = object : ArchiveStoreBackend {
        override fun storeNames(): List<String> = emptyList()
        override fun readStore(rawName: String): StoreSnapshot? = null
    }

    @BeforeTest
    fun setUp() {
        sandbox = Files.createTempDirectory("xjtu-desktop-archive-sec").toFile()
        dataRoot = File(sandbox, "data").apply { mkdirs() }
    }

    @AfterTest
    fun tearDown() {
        sandbox.deleteRecursively()
    }

    @Test
    fun `DesktopArchiveImportTarget putFile 与 removeFile 拒绝路径穿越与非法 suffix`() {
        val target = DesktopArchiveImportTarget(
            storeBackend = emptyStoreBackend,
            files = null,
            dataRoot = dataRoot,
        )
        val outside = File(sandbox, "outside.txt").apply { writeText("keep") }

        val badRelPaths = listOf(
            "agent_sessions/../../outside.txt",
            "agent_sessions/../outside.txt",
            "agent_sessions/./index.json",
            "agent_sessions/..\\..\\outside.txt",
            "agent_sessions/index.json\u0000",
        )
        badRelPaths.forEach { rel ->
            assertFailsWith<IllegalArgumentException>("应拒绝写入：$rel") {
                target.putFile("_123", rel, "pwned")
            }
            assertFalse(target.removeFile("_123", rel), "应拒绝删除：$rel")
        }

        listOf("../evil", "..", ".", "a\\b", "a/b", "bad\u0000").forEach { badSuffix ->
            assertFailsWith<IllegalArgumentException>("应拒绝非法 suffix 写入：$badSuffix") {
                target.putFile(badSuffix, "agent_sessions/index.json", "pwned")
            }
            assertFalse(target.removeFile(badSuffix, "agent_sessions/index.json"))
        }

        // 合法路径仍能正常写入与删除
        target.putFile("_123", "agent_sessions/index.json", "[]")
        val okFile = File(dataRoot, "agent_sessions_123/index.json")
        assertTrue(okFile.isFile)
        assertTrue(target.removeFile("_123", "agent_sessions/index.json"))
        assertFalse(okFile.exists())

        // 目录外文件完好无损
        assertTrue(outside.exists())
        assertEquals("keep", outside.readText())
    }

    @Test
    fun `DesktopArchiveIo writeDirectory 与 dataRootTarget 拒绝越界路径`() {
        val archiveDir = File(sandbox, "archive")
        val escaped = File(sandbox, "escaped.txt")
        listOf("../escaped.txt", "./a.json", "a\\b.json", "/abs.json", "a\u0000b.json").forEach { badRel ->
            assertFailsWith<IllegalArgumentException>("应拒绝写目录：$badRel") {
                ArchiveIo.writeDirectory(mapOf(badRel to "pwned"), archiveDir)
            }
        }
        assertFalse(escaped.exists())

        assertNull(DesktopArchiveIo.dataRootTarget(dataRoot, "accounts/../stores/evil.json"))
        assertNull(DesktopArchiveIo.dataRootTarget(dataRoot, "global/stores/..json"))
        assertNull(DesktopArchiveIo.dataRootTarget(dataRoot, "/global/stores/app_settings.json"))
    }
}
