package com.xjtu.toolbox.archive

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Android 存档导入路径边界校验与 zip 解压上限单测（Issue #594）。 */
class AppArchiveSecurityTest {

    private lateinit var sandbox: File
    private lateinit var filesRoot: File
    private lateinit var cacheRoot: File

    private val noopRoom = object : RoomRowWriter {
        override fun read(relPath: String): String? = null
        override fun writeRows(
            relPath: String,
            add: List<kotlinx.serialization.json.JsonObject>,
            replace: List<kotlinx.serialization.json.JsonObject>,
        ): RowsUndo = RowsUndo.Snapshot(null)
        override fun undoRows(relPath: String, undo: RowsUndo): Boolean = true
    }

    @Before
    fun setUp() {
        sandbox = Files.createTempDirectory("xjtu-app-archive-sec").toFile()
        filesRoot = File(sandbox, "files").apply { mkdirs() }
        cacheRoot = File(sandbox, "cache").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        sandbox.deleteRecursively()
    }

    private inline fun <reified T : Throwable> assertFailsWith(
        message: String? = null,
        crossinline block: () -> Unit,
    ) {
        if (message == null) {
            assertThrows(T::class.java) { block() }
        } else {
            assertThrows(message, T::class.java) { block() }
        }
    }

    @Test
    fun `AndroidArchiveFileWriter 拒绝路径穿越写入与删除，绝不触碰目标目录外文件`() {
        val writer = AndroidArchiveFileWriter(filesRoot, cacheRoot, noopRoom)
        val outside = File(sandbox, "outside.txt").apply { writeText("keep") }

        val badRelPaths = listOf(
            "agent_sessions/../../outside.txt",
            "agent_sessions/../outside.txt",
            "agent_sessions/./index.json",
            "agent_sessions/..\\..\\outside.txt",
            "agent_sessions//outside.txt",
            "agent_sessions/index.json\u0000",
            "schedule/../../outside.txt",
            "schedule/..\\outside.txt",
        )
        badRelPaths.forEach { rel ->
            assertFailsWith<IllegalArgumentException>("应拒绝写入：$rel") {
                writer.write("_123", rel, "pwned")
            }
            assertFalse("应拒绝删除：$rel", writer.delete("_123", rel))
            assertNull("应拒绝读取：$rel", writer.read("_123", rel))
        }

        // 非法 suffix 同样被拒绝
        listOf("../evil", "..", ".", "a\\b", "a/b", "bad\u0000").forEach { badSuffix ->
            assertFailsWith<IllegalArgumentException>("应拒绝非法 suffix 写入：$badSuffix") {
                writer.write(badSuffix, "agent_sessions/index.json", "pwned")
            }
            assertFalse(writer.delete(badSuffix, "agent_sessions/index.json"))
            assertNull(writer.read(badSuffix, "agent_sessions/index.json"))
        }

        assertTrue(outside.exists())
        assertEquals("keep", outside.readText())
    }
}
