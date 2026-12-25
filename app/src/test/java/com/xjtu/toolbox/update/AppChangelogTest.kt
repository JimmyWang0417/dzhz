package com.xjtu.toolbox.update

import com.xjtu.toolbox.settings.ChangelogSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppChangelogTest {

    private val entries = listOf("5.2.1", "5.2.0", "5.1.1", "5.1.0").map { it to VersionChangelog(emptyList()) }

    private fun since(lastSeen: String?, current: String) = AppChangelog.since(lastSeen, current, entries).map { it.first }

    @Test
    fun `升到开发版不弹：它的条目还没写全`() {
        assertEquals(emptyList<String>(), since("5.1.1", "5.2.0-dev.3"))
        assertEquals(emptyList<String>(), since("5.2.0-dev.3", "5.2.0-dev.5"))
    }

    @Test
    fun `开发版升到正式版弹完整的那条`() {
        assertEquals(listOf("5.2.0"), since("5.2.0-dev.12", "5.2.0"))
    }

    @Test
    fun `开发版跨到下一版开发版，补上中间发过的正式版`() {
        assertEquals(listOf("5.2.0"), since("5.2.0-dev.9", "5.2.1-dev.2"))
    }

    @Test
    fun `跨多个正式版堆叠展示，降级不弹`() {
        assertEquals(listOf("5.2.1", "5.2.0"), since("5.1.1", "5.2.1"))
        assertEquals(emptyList<String>(), since("5.2.1", "5.2.0"))
    }

    @Test
    fun `全新安装只给当前那条`() {
        assertEquals(listOf("5.2.0"), since(null, "5.2.0-dev.1"))
    }

    @Test
    fun `随包 JSON 日志与 AppChangelog 一致且格式合法`() {
        val raw = java.io.File("../shared/model/src/commonMain/resources/content/changelog.json").readText(Charsets.UTF_8)
        val parsed = ChangelogSource.parse(raw)
        val expected = AppChangelog.ENTRIES.map { (version, log) -> ChangelogSource.entry(version, log.items, log.issues) }
        assertEquals(expected, parsed)

        val versions = AppChangelog.ENTRIES.map { it.first }
        assertTrue("日志不能为空", versions.isNotEmpty())
        assertEquals("版本号必须唯一", versions.size, versions.toSet().size)
        // 兼容历史两段式版本号（如 5.0、4.8）与预发布标识（如 4.0-beta2）
        val versionRegex = Regex("""^\d+(\.\d+){1,2}(-[A-Za-z0-9.]+)?$""")
        for ((version, log) in AppChangelog.ENTRIES) {
            assertTrue("版本号格式不合法: $version", versionRegex.matches(version))
            assertTrue("$version 的 items 不能为空", log.items.isNotEmpty())
            for ((icon, text) in log.items) {
                assertTrue("$version 存在空图标", icon.isNotBlank())
                assertTrue("$version 存在空文案", text.isNotBlank())
            }
        }
        assertNotNull("当前版本必须有更新日志", AppChangelog.current)
    }
}
