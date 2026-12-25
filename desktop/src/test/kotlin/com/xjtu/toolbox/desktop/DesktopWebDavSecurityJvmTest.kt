package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveIo
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry
import com.xjtu.toolbox.desktop.archive.DesktopArchiveHost
import com.xjtu.toolbox.desktop.archive.DesktopArchiveImport
import com.xjtu.toolbox.platform.dataRootOverride
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.platform.secureKeyValueStore
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 桌面端 WebDAV 凭据保护与默认导出排除专项单测。 */
class DesktopWebDavSecurityJvmTest {

    private fun withRoot(block: (File) -> Unit) {
        val root = Files.createTempDirectory("xjtu-desktop-webdav").toFile()
        dataRootOverride = root
        keyValueStoreRootOverride = root
        try {
            block(root)
        } finally {
            dataRootOverride = null
            keyValueStoreRootOverride = null
        }
    }

    @Test
    fun `webdav_credentials 走 ProtectedKeyValueStore 保护包装`() = withRoot {
        val credStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE)
        assertEquals(
            "ProtectedKeyValueStore",
            credStore::class.simpleName,
            "webdav_credentials 必须纳入桌面端受保护存储包装",
        )
        credStore.putString("password", TEST_DAV_PASSWORD)
        assertEquals(TEST_DAV_PASSWORD, credStore.getString("password"))

        val configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE)
        configStore.putString("url", TEST_DAV_URL)
        assertEquals(TEST_DAV_URL, configStore.getString("url"))
    }

    @Test
    fun `DesktopArchiveHost 默认导出不含 webdav_credentials 与 webdav_sync`() = withRoot {
        val credStore = secureKeyValueStore(ArchiveRegistry.WEBDAV_CREDENTIALS_STORE)
        credStore.putString("password", TEST_DAV_PASSWORD)
        val configStore = keyValueStore(ArchiveRegistry.WEBDAV_SYNC_STORE)
        configStore.putString("url", TEST_DAV_URL)
        keyValueStore("app_settings").putString("dark_mode", "dark")

        val textArchive = DesktopArchiveHost.exportArchive(now = { FIXED_NOW })
        val binaryArchive = DesktopArchiveHost.exportArchiveBinary(now = { FIXED_NOW })
        val zipEntries = ArchiveIo.unzipBytes(DesktopArchiveHost.exportArchiveZipBytes(now = { FIXED_NOW }))

        listOf(textArchive.keys, binaryArchive.keys, zipEntries.keys).forEach { keys ->
            assertTrue("global/stores/app_settings.json" in keys, "普通设置应正常导出：$keys")
            assertTrue(keys.none { ArchiveRegistry.WEBDAV_CREDENTIALS_STORE in it }, "不得导出 webdav_credentials：$keys")
            assertTrue(keys.none { ArchiveRegistry.WEBDAV_SYNC_STORE in it }, "不得导出 webdav_sync：$keys")
        }

        val combined = (textArchive.values + zipEntries.values.map { it.decodeToString() }).joinToString("\n")
        assertFalse(TEST_DAV_PASSWORD in combined, "导出内容不得出现 WebDAV 密码")
        assertFalse(TEST_DAV_URL in combined, "导出内容不得出现 WebDAV 地址")
    }

    @Test
    fun `DesktopArchiveImport planZipBytes 拒绝空包与损坏包`() = withRoot {
        val empty = DesktopArchiveImport.planZipBytes(ByteArray(0), ArchiveImportMode.MERGE)
        assertTrue(empty is ArchivePlanOutcome.Failed, "空压缩包应失败：$empty")

        val broken = DesktopArchiveImport.planZipBytes(byteArrayOf(1, 2, 3, 4), ArchiveImportMode.MERGE)
        assertTrue(broken is ArchivePlanOutcome.Failed, "损坏压缩包应失败：$broken")
    }

    private companion object {
        const val FIXED_NOW = 1_760_000_000_000L
        const val TEST_DAV_PASSWORD = "fake-desktop-dav-password-4321"
        const val TEST_DAV_URL = "https://dav.example.invalid/desktop"
    }
}
