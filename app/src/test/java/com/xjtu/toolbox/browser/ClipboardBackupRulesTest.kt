package com.xjtu.toolbox.browser

import org.junit.Assert.assertEquals
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 系统云备份和换机迁移只带走外观、收藏、战绩、阅读器设置（`data_extraction_rules.xml`）。
 *
 * 写了 `<include>` 就只备份列出的文件，剪贴板提醒过的地址（#1131）、登录信息、小岱记忆、校园卡流水等不在名单里，就不会跟走。
 * `path` 是**精确的文件名**，没有通配符：以前按 `xjtu_cookies*` 这样排除，实际一个也没排掉。
 * 往名单里加文件前，先确认里面没有个人数据。
 */
class ClipboardBackupRulesTest {
    private val rules: Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/data_extraction_rules.xml"))
        .documentElement

    private fun Element.children(): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE }.map { it as Element }

    @Test fun onlyListedPreferenceFilesAreBackedUp() {
        val allowed = setOf(
            "app_settings.xml",
            "schedule_widget_prefs.xml",
            "haptics_prefs.xml",
            "pidai_appearance.xml",
            "venue_favorites.xml",
            "official_service_favorites.xml",
            "games.xml",
            "jiaocai1_reader_prefs.xml",
        )
        val sections = rules.children()
        assertEquals(listOf("cloud-backup", "device-transfer"), sections.map { it.tagName })
        sections.forEach { section ->
            val entries = section.children()
            // 只有 include、只有偏好文件；混进 exclude 会被打包时的 lint 拦下
            assertEquals(section.tagName, setOf("include" to "sharedpref"), entries.map { it.tagName to it.getAttribute("domain") }.toSet())
            assertEquals(section.tagName, allowed, entries.map { it.getAttribute("path") }.toSet())
        }
    }
}
