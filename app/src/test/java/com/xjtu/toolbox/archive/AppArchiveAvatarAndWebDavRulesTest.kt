package com.xjtu.toolbox.archive

import com.xjtu.toolbox.data.InMemorySharedPreferences
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node

/** Android 自定义头像二进制存档、备份排除规则与凭据脱敏专项单测。 */
class AppArchiveAvatarAndWebDavRulesTest {

    private lateinit var sandbox: File
    private lateinit var filesRoot: File
    private lateinit var cacheRoot: File

    private val noopRoom = object : RoomRowWriter {
        override fun read(relPath: String): String? = null
        override fun writeRows(relPath: String, add: List<JsonObject>, replace: List<JsonObject>) = RowsUndo.Snapshot(null)
        override fun undoRows(relPath: String, undo: RowsUndo): Boolean = true
    }

    @Before
    fun setUp() {
        sandbox = Files.createTempDirectory("xjtu-avatar-webdav").toFile()
        filesRoot = File(sandbox, "files").apply { mkdirs() }
        cacheRoot = File(sandbox, "cache").apply { mkdirs() }
    }

    @After
    fun tearDown() {
        sandbox.deleteRecursively()
    }

    @Test
    fun `collectCustomAvatars 仅导出自定义头像且忽略证件照与异常文件`() {
        val accounts = listOf(
            ArchiveAccount("2253415556", "_2253415556", "UNDERGRADUATE", FIXED_NOW),
            ArchiveAccount("2253415557", "_2253415557", "UNDERGRADUATE", FIXED_NOW),
            ArchiveAccount("2253415558", "_2253415558", "UNDERGRADUATE", FIXED_NOW),
        )
        File(filesRoot, "avatar_custom_2253415556.jpg").writeBytes(SAMPLE_JPG)
        File(filesRoot, "avatar_2253415556.jpg").writeBytes(ID_PHOTO_JPG)
        File(filesRoot, "avatar_2253415556.url").writeText("https://hello.invalid/id.jpg")
        File(filesRoot, "avatar_custom_2253415557.jpg").writeBytes(ByteArray(0))
        File(filesRoot, "avatar_custom_2253415558.jpg").writeBytes(ByteArray(OVER_LIMIT))

        val got = AppArchiveHost.collectCustomAvatars(filesRoot, accounts)
        assertEquals(1, got.size)
        assertEquals("_2253415556", got[0].suffix)
        assertEquals(AVATAR_REL, got[0].relPath)
        assertArrayEquals(SAMPLE_JPG, got[0].bytes)
    }

    @Test
    fun `AndroidArchiveFileWriter 原子读写列出删除自定义头像并校验边界`() {
        val writer = AndroidArchiveFileWriter(filesRoot, cacheRoot, noopRoom)
        assertEquals(AVATAR_REL, writer.binaryFileRelPath(AVATAR_REL))
        assertNull(writer.binaryFileRelPath("profile/other.jpg"))

        writer.writeBinary("_2253415556", AVATAR_REL, SAMPLE_JPG)
        assertArrayEquals(SAMPLE_JPG, writer.readBinary("_2253415556", AVATAR_REL))
        assertEquals(listOf(AVATAR_REL), writer.list("_2253415556", "profile"))
        assertFalse(File(filesRoot, "avatar_custom_2253415556.jpg.tmp").exists())

        val idPhoto = File(filesRoot, "avatar_2253415556.jpg").apply { writeBytes(ID_PHOTO_JPG) }
        assertTrue(writer.delete("_2253415556", AVATAR_REL))
        assertNull(writer.readBinary("_2253415556", AVATAR_REL))
        assertEquals(emptyList<String>(), writer.list("_2253415556", "profile"))
        assertArrayEquals(ID_PHOTO_JPG, idPhoto.readBytes())

        listOf("../evil", "..", ".", "a\\b", "a/b", "bad\u0000").forEach { bad ->
            assertThrows(IllegalArgumentException::class.java) { writer.writeBinary(bad, AVATAR_REL, SAMPLE_JPG) }
            assertNull(writer.readBinary(bad, AVATAR_REL))
            assertFalse(writer.delete(bad, AVATAR_REL))
        }
        assertThrows(IllegalArgumentException::class.java) { writer.writeBinary("_2253415556", "profile/avatar.jpg", SAMPLE_JPG) }
        assertThrows(IllegalArgumentException::class.java) { writer.writeBinary("_2253415556", AVATAR_REL, ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { writer.writeBinary("_2253415556", AVATAR_REL, ByteArray(OVER_LIMIT)) }
    }

    @Test
    fun `二进制头像往返导入且镜像失败回滚恢复旧字节`() {
        val acc = ArchiveAccount("2253415556", "_2253415556", "UNDERGRADUATE", FIXED_NOW)
        val avatar = ArchiveBinaryFile("_2253415556", AVATAR_REL, SAMPLE_JPG)
        val bytes = StoreArchive.exportBinary(
            accounts = listOf(acc),
            createdBy = "android",
            appVersion = "test",
            stores = emptyList(),
            files = emptyList(),
            binaryFiles = listOf(avatar),
            options = ExportOptions(includeCredentials = false, now = { FIXED_NOW }),
        )
        assertTrue(bytes.containsKey("accounts/_2253415556/files/$AVATAR_REL"))
        assertTrue(bytes.keys.none { it.endsWith("/avatar.jpg") || it.endsWith(".url") })

        val unzipped = ArchiveIo.unzipBytes(ArchiveIo.zipBytes(bytes))
        val prefs = mutableMapOf<String, InMemorySharedPreferences>()
        val prefsOf: (String) -> InMemorySharedPreferences = { prefs.getOrPut(it) { InMemorySharedPreferences() } }
        val writer = AndroidArchiveFileWriter(filesRoot, cacheRoot, noopRoom)
        val target = AppArchiveImportTarget(prefsOf, AndroidPrefsBackend(prefsOf = prefsOf, namesOf = { prefs.keys.sorted() }), writer, noopRoom)
        val outcome = AppArchiveImport.runBytes(File(sandbox, "backup.zip"), unzipped, File(sandbox, "imported.txt")) { target }
        assertTrue("$outcome", outcome is ArchiveImportOutcome.Imported)
        assertArrayEquals(SAMPLE_JPG, writer.readBinary("_2253415556", AVATAR_REL))

        val oldBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        writer.writeBinary("_2253415556", AVATAR_REL, oldBytes)
        val stale = File(filesRoot, "agent_sessions_2253415556/stale.json").apply {
            parentFile?.mkdirs()
            writeText("{}")
        }
        val failingTarget = object : ArchiveImportTarget by target {
            override fun removeFile(suffix: String, relPath: String): Boolean {
                if (relPath == "agent_sessions/stale.json") error("模拟删旧失败")
                return target.removeFile(suffix, relPath)
            }
        }
        val failing = StoreArchive.exportBinary(
            accounts = listOf(acc),
            createdBy = "android",
            appVersion = "test",
            stores = emptyList(),
            files = listOf(ArchiveFile("_2253415556", "agent_sessions/keep.json", "{}")),
            binaryFiles = listOf(avatar),
            options = ExportOptions(now = { FIXED_NOW + 1 }),
        )
        val plan = StoreArchive.plan(archiveSourceOfBytes(failing), failingTarget, ArchiveImportMode.MIRROR)
        assertTrue(plan is ArchivePlanOutcome.Ok)
        assertTrue(StoreArchive.apply((plan as ArchivePlanOutcome.Ok).plan, failingTarget) is ImportResult.Failed)
        assertArrayEquals(oldBytes, writer.readBinary("_2253415556", AVATAR_REL))
        assertTrue(stale.exists())
    }

    @Test
    fun `data_extraction_rules 不备份 webdav 文件且无通配符`() {
        val xml = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/data_extraction_rules.xml"))
            .documentElement
        listOf("cloud-backup", "device-transfer").forEach { section ->
            val blocks = xml.childElements(section)
            assertTrue("$section 应存在", blocks.isNotEmpty())
            assertTrue(
                "$section 使用 include 白名单时不应混入 exclude",
                blocks.flatMap { it.childElements("exclude") }.isEmpty(),
            )
            val paths = blocks.flatMap { block ->
                block.childElements("include").map { it.getAttribute("path") }
            }
            // 只备份列出的文件：名单非空、没有 webdav 与 archive_written_at，也没有盖住整个目录的写法
            assertTrue("$section 要有 include 名单", paths.isNotEmpty())
            paths.forEach { p ->
                assertFalse(
                    "$section 不该备份 $p",
                    p.startsWith("webdav") || p.startsWith("archive_written_at") || p == "." || '*' in p || '?' in p,
                )
            }
        }
    }

    @Test
    fun `默认导出与 zipBytes 不含凭据及 WebDAV 存储`() {
        val secrets = listOf(
            "fake-campus-pass-9876",
            "fake-session-cookie-5432",
            "demo-llm-token-not-real-1234",
            "fake-webdav-pass-6543",
            "https://dav.example.invalid/xjtu",
        )
        val exported = StoreArchive.exportBinary(
            accounts = emptyList(),
            createdBy = "android",
            appVersion = "test",
            stores = listOf(
                StoreSnapshot("app_settings", mapOf("dark_mode" to StoreValue.S("dark"))),
                StoreSnapshot("xjtu_credentials", mapOf("password" to StoreValue.S(secrets[0]))),
                StoreSnapshot("cookies_normal_2253415556", mapOf("sid" to StoreValue.S(secrets[1]))),
                StoreSnapshot("agent_config_secure_2253415556", mapOf("api_key" to StoreValue.S(secrets[2]))),
                StoreSnapshot(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE, mapOf("password" to StoreValue.S(secrets[3]))),
                StoreSnapshot(ArchiveRegistry.WEBDAV_SYNC_STORE, mapOf("url" to StoreValue.S(secrets[4]))),
            ),
            files = emptyList(),
            binaryFiles = emptyList(),
            options = ExportOptions(includeCredentials = false, now = { FIXED_NOW }),
        )
        val roundTrip = ArchiveIo.unzipBytes(ArchiveIo.zipBytes(exported))
        assertTrue(roundTrip.containsKey("global/stores/app_settings.json"))
        assertTrue(roundTrip.keys.none { ArchiveRegistry.WEBDAV_CREDENTIALS_STORE in it || ArchiveRegistry.WEBDAV_SYNC_STORE in it })
        val allText = roundTrip.values.joinToString("\n") { it.decodeToString() }
        secrets.forEach { assertFalse("泄露敏感值：$it", it in allText) }
    }

    private fun Element.childElements(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE && (it as Element).tagName == tag }
            .map { it as Element }

    private companion object {
        const val FIXED_NOW = 1_760_000_000_000L
        const val OVER_LIMIT = 5 * 1024 * 1024 + 1
        val AVATAR_REL = ArchiveBinaryPaths.CUSTOM_AVATAR_REL
        val SAMPLE_JPG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0x10, 0x20)
        val ID_PHOTO_JPG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE1.toByte(), 0x99.toByte())
    }
}
