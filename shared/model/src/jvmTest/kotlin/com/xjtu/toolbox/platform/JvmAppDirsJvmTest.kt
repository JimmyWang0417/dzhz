package com.xjtu.toolbox.platform

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 数据根 / 缓存根的默认位置：发版后不能改，钉死每个平台的结果。 */
class JvmAppDirsJvmTest {

    private val home = "/Users/u"

    @Test
    fun `macOS 放进 Library，目录名是 bundle id`() {
        assertEquals(File(home, "Library/Application Support/com.xjtu.toolbox"), JvmAppDirs.dataRoot("Mac OS X", home))
        // macOS 上不认 XDG_CACHE_HOME：按系统规范走
        assertEquals(File(home, "Library/Caches/com.xjtu.toolbox"), JvmAppDirs.cacheRoot("Mac OS X", home, "/tmp/xdg"))
    }

    @Test
    fun `Linux 与 Windows 沿用 XDG 风格（已有用户的数据在这里）`() {
        listOf("Linux", "Windows 11").forEach { os ->
            assertEquals(File(home, ".local/share/xjtu-dzhz"), JvmAppDirs.dataRoot(os, home), os)
            assertEquals(File(home, ".cache/xjtu-dzhz"), JvmAppDirs.cacheRoot(os, home, null), os)
            assertEquals(File(home, ".cache/xjtu-dzhz"), JvmAppDirs.cacheRoot(os, home, " "), os)
        }
        assertEquals(File("/tmp/xdg", "xjtu-dzhz"), JvmAppDirs.cacheRoot("Linux", home, "/tmp/xdg"))
    }

    @Test
    fun `macOS 目录名与打包配置的 bundleID 一致`() {
        val gradle = generateSequence(File("").absoluteFile) { it.parentFile }
            .map { File(it, "desktop/build.gradle.kts") }
            .firstOrNull { it.isFile } ?: return
        assertTrue(
            "bundleID = \"${JvmAppDirs.MAC_BUNDLE_ID}\"" in gradle.readText(),
            "desktop/build.gradle.kts 的 bundleID 与 JvmAppDirs.MAC_BUNDLE_ID 不一致",
        )
    }
}
