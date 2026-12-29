// l10n-ignore-file
package com.xjtu.toolbox.faculty

import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.html.dom.HtmlNode
import com.xjtu.toolbox.html.dom.HtmlText

internal object FacultyHtml {
    private val HIDDEN_TAGS = setOf("script", "style", "noscript")
    private val HTML_INVISIBLE = Regex("[\u200B\u00AD]")
    private val HTML_SPACES = Regex("[ \t\n\r\u000C\u00A0]+")

    /**
     * 个人主页字段标签。13 套模板共用同一套标签，各模板只是渲染其中的子集。
     *
     * 顺序重要：长标签必须排在短标签前面，否则「电子邮箱」会被「邮箱」抢先命中。
     */
    private val PROFILE_LABELS = listOf(
        "其他联系方式", "通讯/办公地址", "博士生导师", "硕士生导师",
        "毕业院校", "所在单位", "电子邮箱", "办公地点", "联系方式", "入职时间",
        "个人主页", "性别", "职称", "职务", "学历", "学位", "学科", "邮箱",
    )

    /**
     * 字段块之后紧跟的页面元素，命中即认为字段块结束。
     *
     * 块内最后一个字段没有「下一个标签」兜底，最容易把导航文字吞进来
     * （cn04 实测吞出过 `学科：公共管理学 主页`），所以这里把常见导航词一并列入。
     */
    private val FIELD_BLOCK_STOPPERS = listOf(
        "访问量", "最后更新时间", "版权所有", "当前位置", "中文主页", "陕ICP备",
        "主页", "基本信息", "个人简介", "校内登录", "手机版", "Personal profile",
    )

    /** 值是一个词的字段：职称、学科、单位这类不含空格 */
    private val ATOMIC_LABELS = setOf(
        "性别", "职称", "学历", "学位", "学科", "所在单位", "博士生导师", "硕士生导师", "入职时间", "电子邮箱", "邮箱",
    )

    /** 同一字段块内两个标签之间的最大间隔；超过则认为不是同一块 */
    private const val FIELD_CLUSTER_GAP = 220

    /** 单个字段值的长度上限，防止解析器把后面整段正文吞进来 */
    private const val FIELD_VALUE_MAX = 120

    /** 主页 HTML 里的邮箱是加密十六进制串，长这样就丢弃 */
    private val ENCRYPTED_VALUE_RE = Regex("^[0-9a-f]{32,}$", RegexOption.IGNORE_CASE)

    /** 模板标识：`jszy_cn01` 与 `jszyyyz` / `jszyzwmblan` 两套命名并存 */
    private val TEMPLATE_RE = Regex("""jszy_?([a-z0-9]+)""")

    /** 栏目 URL 语法，跨全部模板一致 */
    private val COLUMN_URL_RE =
        Regex("""/([A-Za-z0-9._-]+)/zh_CN/([a-z]+)/(\d+)/list/index\.htm""")

    /** 筛选项：`|--` 前缀编码层级 */
    private val OPTION_PREFIX_RE = Regex("""^[|\-\s]+""")

    /** 栏目正文的字数上限：有老师把几百篇论文贴进「荣誉称号」，全文留给原页面 */
    private const val SECTION_MAX = 3000

    private val BLOCK_TAGS = setOf(
        "p", "div", "li", "ul", "ol", "tr", "table", "section", "article", "blockquote",
        "h1", "h2", "h3", "h4", "h5", "h6", "dd", "dt", "pre",
    )

    /** 全角空格、&nbsp; 一并压成一个空格：老师爱用它们把「姓　名：」排齐 */
    private val SPACES = Regex("[\\s 　]+")

    private val INVISIBLE = Regex("[​-‍⁠﻿]")

    private val WINGDING_BULLET = Regex("^(?:•\\s*)?[lnqvüØ§]\\s+(?=[一-鿿\\d（(\\[【])")

    private val NUMBERED_BULLET = Regex("^•\\s+(?=(?:\\d+|[一二三四五六七八九十]+)[.、)）]|[（(]\\d+[)）]|\\[\\d+])")

    private val CJK_WRAP = Regex("([一-鿿，。、；：！？）])[ \\t]*\\r?\\n\\s*([一-鿿（])")

    private val PLACEHOLDER_TEXT = Regex("暂未填写|暂无|暂无内容|无|待更新|待补充")

    fun parseFilters(html: String): FacultyFilters {
        val doc = HtmlDom.parseDocument(html)
        return FacultyFilters(
            colleges = parseOptions(doc, "selectByCollege"),
            disciplines = parseOptions(doc, "selectByDiscipline"),
            enrollDisciplines = parseOptions(doc, "selectByEnrollDiscipline"),
            honors = parseOptions(doc, "selectByHonor"),
        )
    }

    private fun HtmlElement.ownText(): String = buildString {
        for (child in childNodes()) {
            when (child) {
                is HtmlText -> append(child.wholeText)
                is HtmlElement -> if (child.tag == "br") append(' ')
            }
        }
    }.replace(HTML_INVISIBLE, "").replace(HTML_SPACES, " ").trim { it <= ' ' }

    private fun decodeTextEntities(text: String): String =
        if ('&' in text) HtmlDom.parseBody(text.replace("<", "&lt;")).wholeText() else text

    /**
     * 解析形如
     * `<li onclick="create_advance_search_conditon.selectByCollege(this,1077)">|--物理学院</li>`
     * 的筛选项。层级由文本前缀 `|--` 的长度推出。
     */
    private fun parseOptions(doc: HtmlElement, fnName: String): List<FacultyOption> {
        val re = Regex("""$fnName\(this,(-?\d+)\)""")
        val seen = mutableSetOf<Int>()
        return doc.elements().filter { it.tag == "li" }.mapNotNull { li ->
            val id = re.find(li.attr("onclick"))?.groupValues?.get(1)?.toIntOrNull()
                ?: return@mapNotNull null
            val rawText = li.ownText().ifBlank { li.text() }
            val prefix = OPTION_PREFIX_RE.find(rawText)?.value.orEmpty()
            val name = rawText.removePrefix(prefix).trim()
            if (name.isEmpty() || !seen.add(id)) return@mapNotNull null
            FacultyOption(id = id, name = name, depth = prefix.count { it == '-' })
        }.toList()
    }

    /**
     * 栏目页正文拆成段落，返回（段落，是否截断）。正文容器各模板不同，按实测依次找：
     * `templateuNN`（多数 cn 模板，取最后一个，前面的可能是侧栏简介）、`#tableBox`（cn09、zwmblan）、
     * `.subs`（cn01、yyz、zwmbhong）、`.r_info`（cn08）。cn07 把正文写成 `<p id=templateuNN><p>…`，
     * 解析器会把外层 `<p>` 提前闭合，内容落到它的兄弟节点上，所以空 `<p>` 改取父节点。
     */
    fun parseSection(html: String): Pair<List<String>, Boolean> {
        val elements = HtmlDom.parseDocument(html).elements().filterNot { it.tag in HIDDEN_TAGS }.toList()
        val box = elements.lastOrNull { it.attr("id").startsWith("templateu", ignoreCase = true) }
            ?: elements.firstOrNull { it.attr("id") == "tableBox" }
            ?: elements.firstOrNull { it.hasClass("subs") }
            ?: elements.firstOrNull { it.hasClass("r_info") }
            ?: return emptyList<String>() to false
        val root = if (box.tag == "p" && box.text().isBlank()) box.parent ?: box else box
        val all = paragraphsOf(root).filterNot { PLACEHOLDER_TEXT.matches(it) }
        var length = 0
        val kept = all.takeWhile { length += it.length; length <= SECTION_MAX }
        if (kept.isEmpty() && all.isNotEmpty()) return listOf(all[0].take(SECTION_MAX) + "…") to true
        return kept to (kept.size < all.size)
    }

    /** 按块级元素和 `<br>` 断行，列表项加圆点，表格一行一段、单元格空格隔开。 */
    private fun paragraphsOf(root: HtmlElement): List<String> {
        val sb = StringBuilder()
        fun visit(node: HtmlNode) {
            when (node) {
                // 源码里的换行只用于排版，夹在两个汉字之间的直接去掉。
                is HtmlText -> sb.append(node.wholeText.replace(CJK_WRAP, "$1$2").replace(SPACES, " "))
                is HtmlElement -> {
                    if (node.tag in HIDDEN_TAGS) return
                    when (node.tag) {
                        "br" -> sb.append('\n')
                        "li" -> sb.append("\n•\u0000")
                        "td", "th" -> sb.append("  ")
                        in BLOCK_TAGS -> sb.append('\n')
                    }
                    node.childNodes().forEach(::visit)
                    if (node.tag in BLOCK_TAGS) sb.append('\n')
                }
            }
        }
        visit(root)
        // 有的页面实体被转义了两遍，解析一次后还剩 &ldquo; 这类字面量，再解一次；零宽字符、BOM 去掉
        val lines = sb.split('\n')
            .map { decodeTextEntities(it).replace(INVISIBLE, "").replace(SPACES, " ").trim() }
            .filter { it.isNotEmpty() }
        // 列表项里再套 <p> 时圆点会单独成行，接到下一行开头
        val out = mutableListOf<String>()
        var bullet = false
        for (line in lines) {
            val text = line.removePrefix("•\u0000").trim()
            val isBullet = line.startsWith("•\u0000")
            when {
                isBullet && text.isEmpty() -> bullet = true
                isBullet || bullet -> { out.add("• $text"); bullet = false }
                else -> out.add(text)
            }
        }
        // Word 粘过来的 Wingdings 圆点显示成字母 l / n，换回圆点；自带编号的列表项不再加圆点
        return out.map { it.replace(WINGDING_BULLET, "• ").replace(NUMBERED_BULLET, "") }
    }

    /**
     * 占位页判定。实测形态：563 字节且 `<title>error</title>`，或干脆 0 字节。
     * 用长度 + 标题双条件，避免把内容极简的真主页（最小的约 13 KB）误杀。
     */
    fun isUnavailablePage(html: String): Boolean {
        if (html.isBlank()) return true
        if (html.length > 2000) return false
        val title = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
            .find(html)?.groupValues?.get(1)?.trim().orEmpty()
        return title.isEmpty() || title.equals("error", ignoreCase = true)
    }

    fun parseHomepage(html: String, url: String): FacultyProfile {
        val doc = HtmlDom.parseDocument(html)

        val template = TEMPLATE_RE.find(html)?.groupValues?.get(1).orEmpty()

        // <title> 格式跨模板一致：「{姓名} 西安交通大学教师主页管理系统 {栏目} {语言}」
        val titleName = doc.selectFirst("title")?.text().orEmpty()
            .replace(HTML_INVISIBLE, "").replace(HTML_SPACES, " ")
            .substringBefore("西安交通大学")
            .trim()

        // 文本里的 &nbsp;（ ）会破坏标签匹配，统一成普通空格
        val text = doc.selectFirst("body")?.text().orEmpty().replace(' ', ' ')

        return FacultyProfile(
            template = template,
            titleName = titleName,
            fields = parseFields(text),
            columns = parseColumns(doc, url),
        )
    }

    /**
     * 标签驱动的字段解析——13 套模板通吃的关键。
     *
     * 做法：
     * 1. 全文找出所有 `标签：` 的位置，长标签优先、重叠的丢弃
     *    （否则「电子邮箱：」里的「邮箱：」会被重复计一次）。
     * 2. 按位置聚簇：相邻标签间隔小于 [FIELD_CLUSTER_GAP] 才算同一块，取**最大的一簇**。
     *    这一步是为了避开老师在自定义栏目里手打的伪字段
     *    （zwmblan 模板常见「姓　名：李兵　职　称：二级教授」这类富文本）。
     * 3. 每个标签的值 = 到下一个标签之间的文本，再按结束标记与长度上限截断。
     */
    private data class FieldHit(val start: Int, val valueStart: Int, val label: String)

    private fun parseFields(text: String): Map<String, String> {
        val block = findLargestFieldCluster(text) ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        block.forEachIndexed { i, hit ->
            val end = block.getOrNull(i + 1)?.start ?: minOf(text.length, hit.valueStart + FIELD_VALUE_MAX)
            val value = extractFieldValue(hit.label, text.substring(hit.valueStart, end.coerceAtLeast(hit.valueStart)))
            if (value != null && hit.label !in out) out[hit.label] = value
        }
        return out
    }

    private fun findLargestFieldCluster(text: String): List<FieldHit>? {
        val hits = PROFILE_LABELS.flatMap { label ->
            Regex(Regex.escape(label) + """\s*[：:]\s*""").findAll(text)
                .map { m -> FieldHit(m.range.first, m.range.last + 1, label) }
        }.sortedBy { it.start }
        if (hits.isEmpty()) return null

        val unique = mutableListOf<FieldHit>()
        for (h in hits) {
            val prev = unique.lastOrNull()
            if (prev == null || h.start >= prev.valueStart) unique.add(h)
        }
        val clusters = mutableListOf<MutableList<FieldHit>>()
        for (h in unique) {
            val current = clusters.lastOrNull()
            if (current != null && h.start - current.last().valueStart <= FIELD_CLUSTER_GAP) current.add(h)
            else clusters.add(mutableListOf(h))
        }
        return clusters.maxByOrNull { it.size }
    }

    private fun extractFieldValue(label: String, raw: String): String? {
        var value = raw
        FIELD_BLOCK_STOPPERS.forEach { stopper ->
            val at = value.indexOf(stopper)
            if (at >= 0) value = value.substring(0, at)
        }
        value = value.trim().trim('|', '-', '·').trim()
        // 块里最后一个字段后面常紧跟导航字，单值字段只留第一个词。
        if (label in ATOMIC_LABELS) value = value.substringBefore(' ')
        if (label == "联系方式" && value.none { it.isDigit() || it == '@' }) return null
        if (value.isEmpty() || value.length > FIELD_VALUE_MAX) return null
        // 主页上的邮箱是密文，丢弃后改用 JSON 中的明文。
        return value.takeUnless { ENCRYPTED_VALUE_RE.matches(it) }
    }

    /**
     * 解析主页栏目导航。
     *
     * 只认 URL 语法不认 DOM 结构，因此对全部模板有效。
     * 同一栏目在页面里往往出现多次（顶部导航 + 侧栏 + 页脚），按 columnId 去重，
     * 并保留第一个非空的链接文本作为标题。
     */
    private fun parseColumns(doc: HtmlElement, pageUrl: String): List<FacultyColumn> {
        val siteId = FacultyUrls.siteOf(pageUrl).orEmpty()

        // 先按文档顺序收集，并记录每个链接的 <ul> 嵌套深度。
        // 层级不能丢：导航是「一级栏目 > 二级页面」的两级树，拍平会产生同名重复条目。
        data class Raw(val column: FacultyColumn, val ulDepth: Int)

        val raws = mutableListOf<Raw>()
        val seen = mutableSetOf<Long>()
        doc.elements().filter { it.tag == "a" }.forEach { a ->
            val m = COLUMN_URL_RE.find(a.attr("href")) ?: return@forEach
            val (owner, type, idText) = m.destructured
            // 排除指向别人主页的链接（模板页脚偶有友情链接）
            if (siteId.isNotEmpty() && owner != siteId) return@forEach
            val columnId = idText.toLongOrNull() ?: return@forEach
            if (!seen.add(columnId)) return@forEach
            raws.add(
                Raw(
                    FacultyColumn(
                        type = type,
                        columnId = columnId,
                        url = FacultyUrls.absoluteUrl(m.value),
                        title = a.text().trim(),
                    ),
                    ulDepth = generateSequence(a.parent) { it.parent }.count { it.tag == "ul" },
                )
            )
        }
        if (raws.isEmpty()) return emptyList()

        // 各模板的导航嵌在不同层数的容器里，所以按本页最小值归一化，
        // 而不是假设某个固定深度。没有嵌套的模板会全部落到 0，退化成平铺列表。
        val base = raws.minOf { it.ulDepth }
        var currentSection: Long? = null
        return raws.map { raw ->
            val depth = (raw.ulDepth - base).coerceIn(0, 1)
            if (depth == 0) {
                currentSection = raw.column.columnId
                raw.column.copy(depth = 0, parentId = null)
            } else {
                raw.column.copy(depth = 1, parentId = currentSection)
            }
        }
    }
}
