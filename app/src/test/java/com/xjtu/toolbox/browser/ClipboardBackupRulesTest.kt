package com.xjtu.toolbox.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * #1131 审核：剪贴板识别落盘的 `school_link_clipboard` 偏好文件存着「上一次提醒过的目标地址」（可能带路径 / 参数）
 * 和开关，页面承诺「只在本机」，不能跟着系统云备份或换机迁移走。
 * 所以 `data_extraction_rules.xml` 的 `<cloud-backup>` 与 `<device-transfer>` 都必须排除它——这里扫源文件拦一道，
 * 谁以后把它从规则里删掉、或写成 Android 不认的通配符，单测先红。
 *
 * **规则语义（Android 自动备份）**：`domain="sharedpref"` 的 `path` 是**精确的偏好文件名**，没有通配符 / 前缀匹配；
 * 只允许省略 `.xml` 后缀（写 `school_link_clipboard` 或 `school_link_clipboard.xml` 等价）。
 * 所以 `school_link_clipboard*` 是排不掉 `school_link_clipboard.xml` 的——本测试刻意按精确路径校验，不再自己造一套前缀匹配。
 */
class ClipboardBackupRulesTest {
    private val rules: Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/xml/data_extraction_rules.xml"))
        .documentElement

    private fun Element.sections(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE && (it as Element).tagName == tag }
            .map { it as Element }

    private fun Element.excludedSharedPrefPatterns(): List<String> =
        sections("exclude")
            .filter { it.getAttribute("domain") == "sharedpref" }
            .map { it.getAttribute("path") }

    /** 一条 sharedpref 规则是否精确排除到给定的偏好文件（与 Android 同口径：精确文件名，可选 `.xml`，无通配符）。 */
    private fun String.excludesPref(prefFile: String): Boolean {
        if ('*' in this || '?' in this || this.contains("..")) return false
        return this == prefFile || this == prefFile.removeSuffix(".xml")
    }

    /** 所有规则合计上，[prefFile] 是否被排除。 */
    private fun List<String>.covers(prefFile: String): Boolean = any { it.excludesPref(prefFile) }

    @Test fun clipboardLinkPrefsAreExcludedByExactNameFromCloudBackupAndDeviceTransfer() {
        val prefFile = "school_link_clipboard.xml"
        listOf("cloud-backup", "device-transfer").forEach { section ->
            val blocks = rules.sections(section)
            assertTrue("规则里应有 <$section>", blocks.isNotEmpty())
            blocks.forEach { block ->
                assertTrue(
                    "<$section> 必须按精确文件名排除 school_link_clipboard：${block.excludedSharedPrefPatterns()}",
                    block.excludedSharedPrefPatterns().covers(prefFile),
                )
            }
        }
        // 既有凭据类排除还在（没有把整块规则改坏）
        val cloud = rules.sections("cloud-backup").first()
        assertTrue(cloud.excludedSharedPrefPatterns().any { it.startsWith("xjtu_credentials") })
    }

    @Test fun backupRulesDoNotUseWildcardsThatAndroidIgnores() {
        val prefFile = "school_link_clipboard.xml"
        // Android 的备份 path 不支持通配符：`school_link_clipboard*` 不覆盖 school_link_clipboard.xml
        assertFalse("通配符前缀不算排除（Android 不认）", "school_link_clipboard*".excludesPref(prefFile))
        assertFalse("问号不算排除", "school_link_clipboard.?ml".excludesPref(prefFile))
        // 省略 .xml 后缀是同一条规则的合法写法
        assertTrue("school_link_clipboard".excludesPref(prefFile))
        assertTrue("school_link_clipboard.xml".excludesPref(prefFile))
        // 规则里新增的那两条必须用精确文件名（已有规则的存量写法是另一回事，不把它们混进这条断言）
        listOf("cloud-backup", "device-transfer").forEach { section ->
            rules.sections(section).forEach { block ->
                block.excludedSharedPrefPatterns().forEach { pattern ->
                    if (pattern.startsWith("school_link_clipboard")) {
                        assertTrue(
                            "<$section> 的 school_link_clipboard 排除项必须是精确文件名，不能带通配符：$pattern",
                            '*' !in pattern && '?' !in pattern,
                        )
                    }
                }
            }
        }
    }
}
