package com.xjtu.toolbox.nav

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/**
 * 清单守卫（#1056）：整个包不能再被系统当成「浏览器类应用」。
 *
 * 背景：Android 的 `IntentFilter.handleAllWebDataURI()` 把「ACTION_VIEW + CATEGORY_BROWSABLE + http/https
 * 且不带 host」的过滤器视为「处理全部网页」，`AppUtils.isBrowserApp()` 据此把整个包判成浏览器候选。
 * 原生 Android 随后直接隐藏应用信息里的「默认打开」项，MagicOS 则把「在应用中打开支持的链接」整项置灰、
 * 详情页不列任何域名——于是 `MainActivity` 上声明接管的 xjtu.edu.cn 过滤器永远没法手动开启。
 * 编译器、lint、单测都发现不了这件事（只有真机设置页看得见），所以在这里扫源清单拦一道。
 */
class BrowserClassManifestGuardTest {

    private val manifest: Element = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/AndroidManifest.xml"))
        .documentElement

    private fun Element.children(tag: String): List<Element> =
        (0 until childNodes.length).map { childNodes.item(it) }
            .filter { it.nodeType == Node.ELEMENT_NODE && (it as Element).tagName == tag }
            .map { it as Element }

    private fun Element.dataValues(attr: String): List<String> =
        children("data").mapNotNull { it.getAttribute(attr).takeIf(String::isNotEmpty) }

    private fun Element.hasCategory(name: String): Boolean =
        children("category").any { it.getAttribute("android:name") == name }

    private fun Element.actions(): List<String> = children("action").map { it.getAttribute("android:name") }

    /** 清单里所有带 intent-filter 的导出组件（activity 与 activity-alias），连同它们的过滤器。 */
    private fun exportedFilters(): List<Pair<String, Element>> =
        manifest.children("application").flatMap { app ->
            (app.children("activity") + app.children("activity-alias"))
                .filter { it.getAttribute("android:exported") == "true" }
                .flatMap { component ->
                    component.children("intent-filter").map { component.getAttribute("android:name") to it }
                }
        }

    @Test
    fun `没有任何导出组件声明不带 host 的 http 或 https VIEW 过滤器`() {
        val offenders = exportedFilters().filter { (_, filter) ->
            val schemes = filter.dataValues("android:scheme").map { it.lowercase() }
            val hosts = filter.dataValues("android:host")
            val web = schemes.any { it == "http" || it == "https" }
            web &&
                Intent.ACTION_VIEW in filter.actions() &&
                filter.hasCategory(Intent.CATEGORY_BROWSABLE) &&
                hosts.isEmpty()
        }.map { (component, _) -> component }
        assertTrue(
            "这些导出组件声明了不带 host 的 http/https VIEW+BROWSABLE 过滤器，整个包会被系统判成浏览器，" +
                "「打开支持的链接」将无法开启（见 AndroidManifest.xml 里 ReadWithPidai 的注释）：$offenders",
            offenders.isEmpty(),
        )
    }

    @Test
    fun `学校域名过滤器仍带 DEFAULT、BROWSABLE 与主机白名单，且不写 autoVerify`() {
        val school = exportedFilters().map { it.second }.singleOrNull { filter ->
            "https" in filter.dataValues("android:scheme").map { it.lowercase() } && "xjtu.edu.cn" in filter.dataValues("android:host")
        }
        assertNotNull("清单里找不到 xjtu.edu.cn 的 https 过滤器", school)
        school!!
        assertEquals(listOf(Intent.ACTION_VIEW), school.actions())
        // 缺 CATEGORY_DEFAULT 系统不会把隐式链接交给它；BROWSABLE 是网页链接必需
        assertTrue(school.hasCategory(Intent.CATEGORY_DEFAULT))
        assertTrue(school.hasCategory(Intent.CATEGORY_BROWSABLE))
        assertEquals(setOf("xjtu.edu.cn", "*.xjtu.edu.cn"), school.dataValues("android:host").toSet())
        // http 与 https 都声明（选中文字点「打开」按 http 派发），但 http 不得单独存在、也不得不带 host
        assertEquals(setOf("http", "https"), school.dataValues("android:scheme").map { it.lowercase() }.toSet())
        // 学校不放 assetlinks.json，autoVerify 必然失败；刻意不写，靠用户手动批准
        assertTrue(school.getAttribute("android:autoVerify").isEmpty())
    }

    @Test
    fun `小岱的选中文字入口用 PROCESS_TEXT 而不是通配网页的 VIEW`() {
        val reader = exportedFilters().filter { it.first == ".agent.ReadWithPidai" }.map { it.second }
        val processText = reader.singleOrNull { Intent.ACTION_PROCESS_TEXT in it.actions() }
        assertNotNull("小岱缺少选中文字的 PROCESS_TEXT 入口", processText)
        processText!!
        assertTrue(processText.hasCategory(Intent.CATEGORY_DEFAULT))
        assertEquals(listOf("text/plain"), processText.dataValues("android:mimeType"))
        // 分享入口仍由「小岱收纳」承接
        val share = exportedFilters().filter { it.first == ".agent.ShareWithPidai" }.map { it.second }
        assertTrue(share.any { Intent.ACTION_SEND in it.actions() })
        assertTrue(share.any { Intent.ACTION_SEND_MULTIPLE in it.actions() })
    }
}
