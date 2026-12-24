package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.readBundledText
import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class CampusGuideTest {

    private val markdown = runBlocking { readBundledText(CAMPUS_GUIDE_FILE) }
    private val guide = parseCampusGuide(markdown)

    /** 各节的行，去掉第一节之前的说明。 */
    private val body = markdown.lines().dropWhile { !it.startsWith("## ") }

    @Test
    fun sharedToolArgumentsPreserveCatalogSectionAndLimit() = runBlocking {
        suspend fun invoke(raw: String) = campusGuideText(Json.parseToJsonElement(raw).jsonObject)
        assertEquals(campusGuideText(null, null, null), invoke("{}"))
        assertEquals(campusGuideText(null, "选课", null), invoke("""{"section":"选课","query":null}"""))
        val first = campusGuideText("学生", null, 1)
        assertEquals(first, invoke("""{"query":"学生","limit":"1"}"""))
        assertEquals(first, invoke("""{"query":"学生","limit":1}"""))
        assertEquals(campusGuideText("学生", "选课", 2), invoke("""{"query":"学生","section":"选课","limit":2}"""))
    }

    private fun top(query: String) =
        rankCampusGuide(guide, query).firstOrNull()?.title ?: error("「$query」没有命中")

    private fun text(query: String?, section: String?, limit: Int?) = runBlocking { campusGuideText(query, section, limit) }

    // ── 底稿格式：下面三条专抓改 Markdown 时的手误 ──

    @Test
    fun `每一行都收得进来，写错格式的行会被静默丢掉`() {
        val bad = body.filter { it.isNotBlank() && !it.startsWith("## ") && !Regex("""- \*\*.+?\*\*.*｜.+""").matches(it) }
        assertTrue(bad.isEmpty(), "这些行不是 `- **《条目》**｜要点｜出处·年份`：\n" + bad.joinToString("\n") { it.take(60) })
        assertEquals(body.count { it.startsWith("- ") }, guide.size)
        assertTrue(guide.size > 180, "只解析出 ${guide.size} 条")
        assertTrue(guide.any { it.title == "《新生百问｜你的大学\"联络簿\"》" }, guide.take(3).joinToString { it.title })
    }

    @Test
    fun `节号从一开始连着排，每节都有条目`() {
        val sections = body.filter { it.startsWith("## ") }.map { it.removePrefix("## ").trim() }
        assertEquals(List(sections.size) { chineseNumber(it + 1) }, sections.map { it.substringBefore('、') })
        assertEquals(sections, guide.map { it.section }.distinct())
    }

    @Test
    fun `「见第几节《某条》」和提到的工具都找得到`() {
        val refs = guide.flatMap { e -> Regex("第([一二三四五六七八九十]+)节(《[^》]+》)?").findAll(e.text).map { e to it } }
        assertTrue(refs.isNotEmpty())
        refs.forEach { (entry, ref) ->
            val (number, title) = ref.destructured
            val section = guide.filter { it.section.startsWith("$number、") }
            assertTrue(section.isNotEmpty(), "${entry.title} 引用的第${number}节不存在")
            assertTrue(title.isEmpty() || section.any { title in it.title }, "${entry.title} 引用的 $title 不在第${number}节")
        }

        val drawn = (AppJson.parseToJsonElement(agentToolDefinitions(AgentCapability.entries.toSet())) as JsonArray)
            .map { it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content }
        val used = guide.flatMap { e -> Regex("get_[a-z_]+").findAll(e.text).map { it.value } }
        assertTrue("get_notifications" in used)
        assertEquals(emptySet(), used.toSet() - drawn.toSet(), "提到了不存在的工具")
    }

    private fun chineseNumber(n: Int): String {
        val digits = "一二三四五六七八九"
        val tens = when (n / 10) { 0 -> ""; 1 -> "十"; else -> "${digits[n / 10 - 1]}十" }
        return tens + if (n % 10 == 0) "" else digits[n % 10 - 1]
    }

    // ── 检索 ──

    @Test
    fun `第一节之前的说明不收，Windows 换行也认`() {
        val expected = listOf(CampusGuideEntry("一、甲", "《乙》", "《乙》｜丙｜丁·2026"))
        val source = "# 标题\n\n- 说明\n\n## 一、甲\n- **《乙》**｜**丙**｜丁·2026\n"
        assertEquals(expected, parseCampusGuide(source))
        assertEquals(expected, parseCampusGuide(source.replace("\n", "\r\n")))
    }

    @Test
    fun `口语问句也能找到对应条目`() {
        assertTrue("转专业" in top("怎么转专业"))
        assertTrue("校园网" in top("校园网流量怎么收费"))
        assertTrue("补考" in top("补考可以考几次"))
        assertTrue("图书馆" in top("兴庆图书馆几点关门"))
        assertTrue("VPN" in top("校外怎么连vpn"))
    }

    @Test
    fun `不相关的词不硬凑`() {
        assertTrue(rankCampusGuide(guide, "量子纠缠").isEmpty())
        assertTrue("没有" in text("量子纠缠", null, null))
    }

    @Test
    fun `无参数给目录，只给节名列整节`() {
        assertTrue(text(null, null, null).startsWith("校园指南共"))
        val sec = text(null, "选课", null)
        assertTrue("【三、选课】" in sec && "《第四轮补退选》" in sec)
        assertTrue("没有「火星」这一节" in text(null, "火星", null))
        assertEquals(10, text("学生", null, 50).lines().count { it.startsWith("【") })
    }
}
