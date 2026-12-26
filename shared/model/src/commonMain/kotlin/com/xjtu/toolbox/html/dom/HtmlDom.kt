package com.xjtu.toolbox.html.dom

/**
 * 纯 Kotlin 的宽容 HTML DOM，供正文渲染和表单解析使用。
 *
 * 正文渲染使用 [HtmlDom.parseBody]，表单解析使用保留文档结构的 [HtmlDom.parseDocument]。
 * - [HtmlText.text] 把空白（含 `&nbsp;`）折成一个空格，不裁两端（同 jsoup `TextNode.text()`）；
 * - [HtmlElement.wholeText] 原样拼接后代文本，`<br>` 记作换行（同 jsoup `Element.wholeText()`）；
 * - 正文模式省略 `html`、`body` 外壳并跳过 `head`、`script`、`style`、`title` 等内容；
 * - 遇到块级开标签时自动闭合未闭合的 `<p>`，新的 `<li>` 闭合上一个 `<li>`；`<pre>` 开头紧跟的换行丢掉；
 * - 实体按名字表 + 十进制 / 十六进制数字引用解码，认不出的原样保留。
 */
sealed class HtmlNode

class HtmlText internal constructor(val wholeText: String) : HtmlNode() {
    fun text(): String = WHITESPACE.replace(wholeText, " ")

    private companion object {
        val WHITESPACE = Regex("[ \\t\\n\\r\\u000C\\u00A0]+")
    }
}

class HtmlElement internal constructor(
    /** 小写标签名（同 jsoup `normalName()`）。 */
    val tag: String,
    private val attributes: Map<String, String> = emptyMap(),
    val parent: HtmlElement? = null,
) : HtmlNode() {
    internal val nodes: MutableList<HtmlNode> = mutableListOf()

    fun childNodes(): List<HtmlNode> = nodes

    fun normalName(): String = tag
    fun hasAttr(name: String): Boolean = name.lowercase() in attributes

    /** 仅在显式开启时读取原始脚本文本；绝不执行脚本，也不计入可见文本。 */
    var scriptData: String? = null
        internal set

    fun attr(name: String): String = attributes[name.lowercase()].orEmpty()
    fun children(): List<HtmlElement> = nodes.filterIsInstance<HtmlElement>()

    /** 深度优先找第一个标签名为 [tag] 的元素（含自身，同 jsoup `selectFirst`）。 */
    fun selectFirst(tag: String): HtmlElement? = elements().firstOrNull { it.tag == tag }

    fun hasClass(name: String): Boolean =
        attr("class").split(' ', '\t', '\n', '\r', '\u000C').any { it.equals(name, ignoreCase = true) }

    /** 深度优先按文档顺序遍历元素，包含自身。 */
    fun elements(): Sequence<HtmlElement> = sequence {
        val pending = ArrayDeque<HtmlElement>()
        pending.addLast(this@HtmlElement)
        while (pending.isNotEmpty()) {
            val element = pending.removeLast()
            yield(element)
            for (child in element.nodes.asReversed()) {
                if (child is HtmlElement) pending.addLast(child)
            }
        }
    }

    /** 合并行内文本，折叠空白，并在块级元素和换行处插入空格。 */
    fun text(): String = textExcluding { false }

    fun textExcluding(skip: (HtmlElement) -> Boolean): String =
        buildString { appendText(this@HtmlElement, false, skip) }.trim { it <= ' ' }

    private fun StringBuilder.appendText(element: HtmlElement, preserveWhitespace: Boolean, skip: (HtmlElement) -> Boolean) {
        val preserve = preserveWhitespace || element.tag in PRESERVE_WHITESPACE
        for (child in element.nodes) {
            when (child) {
                is HtmlText -> {
                    if (preserve) {
                        append(child.wholeText)
                    } else {
                        for (char in child.wholeText) {
                            when (char) {
                                ' ', '\t', '\n', '\r', '\u000C', '\u00A0' -> appendSpace()
                                '\u200B', '\u00AD' -> Unit
                                else -> append(char)
                            }
                        }
                    }
                }
                is HtmlElement -> {
                    if (skip(child)) continue
                    val block = child.tag in BLOCK_TAGS
                    if (block || child.tag == "br") appendSpace()
                    appendText(child, preserve, skip)
                    if (block) appendSpace()
                }
            }
        }
    }

    private fun StringBuilder.appendSpace() {
        if (isNotEmpty() && last() != ' ') append(' ')
    }

    private companion object {
        val PRESERVE_WHITESPACE = setOf("pre", "plaintext", "title", "textarea")
        val BLOCK_TAGS = setOf(
            "html", "head", "body", "title", "address", "article", "aside", "blockquote",
            "caption", "center", "dd", "details", "dialog", "dir", "div", "dl", "dt", "fieldset",
            "figcaption", "figure", "footer", "form", "h1", "h2", "h3", "h4", "h5", "h6",
            "header", "hgroup", "hr", "li", "main", "menu", "nav", "ol", "p", "pre", "section",
            "summary", "table", "tbody", "td", "tfoot", "th", "thead", "tr", "ul",
        )
    }

    fun wholeText(): String = buildString { appendWhole(this@HtmlElement) }

    private fun StringBuilder.appendWhole(el: HtmlElement) {
        for (child in el.nodes) {
            when (child) {
                is HtmlText -> append(child.wholeText)
                is HtmlElement -> if (child.tag == "br") append('\n') else appendWhole(child)
            }
        }
    }
}

object HtmlDom {

    private val VOID_TAGS = setOf(
        "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta",
        "param", "source", "track", "wbr",
    )

    /** 内容整段丢弃的元素。 */
    private val SKIP_TAGS = setOf("head", "script", "style", "title", "template", "noscript")
    private val TEXT_TAGS = setOf("title", "textarea")
    private val RAW_TAGS = TEXT_TAGS + setOf("script", "style", "noscript", "iframe", "xmp", "noembed", "noframes")

    /** 不进树的外壳。 */
    private val SHELL_TAGS = setOf("html", "body")
    private val HEAD_TAGS = setOf("head", "base", "link", "meta", "title", "script", "style", "noscript", "template", "noframes")

    /** 开标签时会自动闭合未闭合 `<p>` 的块级元素（HTML 规范的那张表里常见的部分）。 */
    private val CLOSES_P = setOf(
        "address", "article", "aside", "blockquote", "div", "dl", "fieldset", "figure", "footer",
        "form", "h1", "h2", "h3", "h4", "h5", "h6", "header", "hr", "main", "nav", "ol", "p",
        "pre", "section", "table", "ul",
    )

    /** 解析成一个虚拟 `body` 元素。 */
    fun parseBody(html: String): HtmlElement = parse(html, bodyOnly = true)

    /** 保留头部、标题和正文元素，供需要查询整页的调用方使用。 */
    fun parseDocument(html: String): HtmlElement = parse(html, bodyOnly = false)

    fun parseWithScriptData(html: String): HtmlElement = parse(html, bodyOnly = false, keepScripts = true)

    private fun parse(html: String, bodyOnly: Boolean, keepScripts: Boolean = false): HtmlElement =
        HtmlDomParser(html, bodyOnly, keepScripts).parse()

    private class HtmlDomParser(
        private val html: String,
        private val bodyOnly: Boolean,
        private val keepScripts: Boolean,
    ) {
        private val root = HtmlElement(if (bodyOnly) "body" else "#root")
        private val stack = ArrayList<HtmlElement>().apply { add(root) }
        private val n = html.length
        private val text = StringBuilder()
        private var i = 0

        fun parse(): HtmlElement {
            while (i < n) step()
            flushText()
            return root
        }

        private fun step() {
            val c = html[i]
            if (c != '<') {
                text.append(c)
                i++
                return
            }
            if (skipMarkup()) return
            handleTag(c)
        }

        // 注释 / doctype / CDATA / 处理指令
        private fun skipMarkup(): Boolean {
            if (html.startsWith("<!--", i)) {
                flushText()
                val end = html.indexOf("-->", i + 4)
                i = if (end < 0) n else end + 3
                return true
            }
            if (i + 1 < n && (html[i + 1] == '!' || html[i + 1] == '?')) {
                flushText()
                i = skipPastAngle(i)
                return true
            }
            return false
        }

        private fun handleTag(openChar: Char) {
            val closing = i + 1 < n && html[i + 1] == '/'
            val nameStart = if (closing) i + 2 else i + 1
            if (nameStart >= n || !isAsciiLetter(html[nameStart])) {
                // 不是标签（比如 "a < b"），当普通文字
                text.append(openChar)
                i++
                return
            }
            val nameEnd = readTagNameEnd(nameStart)
            val tag = html.substring(nameStart, nameEnd).lowercase()
            val tagEnd = findTagEnd(html, nameEnd)
            if (!bodyOnly && tagEnd == n) {
                i = n
                return
            }
            val attrText = html.substring(nameEnd, tagEnd.coerceAtMost(n))
            i = if (tagEnd >= n) n else tagEnd + 1
            flushText()
            if (closing) handleClosingTag(tag) else handleOpeningTag(tag, attrText)
        }

        private fun readTagNameEnd(from: Int): Int {
            var j = from
            while (j < n && (html[j].isLetterOrDigit() || html[j] == '-' || html[j] == ':')) j++
            return j
        }

        private fun handleClosingTag(tag: String) {
            when {
                bodyOnly && (tag in SHELL_TAGS || tag in SKIP_TAGS) -> Unit
                tag == "br" -> stack.last().nodes += HtmlElement("br", parent = stack.last())
                tag == "p" && !closeTo("p") -> stack.last().nodes += HtmlElement("p", parent = stack.last())
                else -> closeTo(tag)
            }
        }

        private fun handleOpeningTag(tag: String, attrText: String) {
            if (!bodyOnly && tag !in SHELL_TAGS && tag !in HEAD_TAGS) openImplicitBody()
            if (!bodyOnly && tag in RAW_TAGS) {
                handleRawTag(tag, attrText)
                return
            }
            if (bodyOnly && tag in SKIP_TAGS) {
                i = skipPastAngle(html.indexOf("</$tag", i, ignoreCase = true))
                return
            }
            if (bodyOnly && tag in SHELL_TAGS) return
            closeImplicitParents(tag)
            appendElement(tag, attrText)
        }

        private fun handleRawTag(tag: String, attrText: String) {
            val parent = stack.last()
            val element = HtmlElement(tag, parseAttributes(attrText), parent)
            parent.nodes += element
            val end = findRawTextEnd(html, tag, i)
            if (keepScripts && tag == "script") element.scriptData = html.substring(i, end)
            if (tag in TEXT_TAGS && end > i) {
                val contents = if (tag == "textarea" && html.getOrNull(i) == '\n') i + 1 else i
                element.nodes += HtmlText(decodeEntities(html.substring(contents, end)))
            }
            i = skipPastAngle(end)
        }

        private fun closeImplicitParents(tag: String) {
            if (tag in CLOSES_P && stack.any { it.tag == "p" }) closeTo("p")
            if (tag == "li") {
                val li = stack.indexOfLast { it.tag == "li" }
                val list = stack.indexOfLast { it.tag == "ul" || it.tag == "ol" }
                if (li > 0 && li > list) closeTo("li")
            }
            closeTableImplicit(tag)
        }

        private fun closeTableImplicit(tag: String) {
            val tableIdx = stack.indexOfLast { it.tag == "table" }
            if (tableIdx < 0) return
            when (tag) {
                "td", "th" -> {
                    val cellIdx = stack.indexOfLast { it.tag == "td" || it.tag == "th" }
                    if (cellIdx > tableIdx) while (stack.size > cellIdx) stack.removeAt(stack.size - 1)
                }
                "tr" -> {
                    val rowIdx = stack.indexOfLast { it.tag == "tr" }
                    if (rowIdx > tableIdx) while (stack.size > rowIdx) stack.removeAt(stack.size - 1)
                }
            }
        }

        private fun appendElement(tag: String, attrText: String) {
            val parent = stack.last()
            val el = HtmlElement(tag, parseAttributes(attrText), parent)
            parent.nodes += el
            val selfClosing = attrText.trimEnd().endsWith("/")
            if (tag !in VOID_TAGS && !selfClosing) stack += el
        }

        private fun openImplicitBody() {
            val parent = stack.last()
            if (parent.tag == "#root" || parent.tag == "html") {
                val body = HtmlElement("body", parent = parent)
                parent.nodes += body
                stack += body
            }
        }

        private fun flushText() {
            if (text.isEmpty()) return
            var raw = decodeEntities(text.toString())
            text.clear()
            if (!bodyOnly && raw.isNotBlank()) openImplicitBody()
            val parent = stack.last()
            if (parent.tag == "pre" && parent.nodes.isEmpty() && raw.startsWith("\n")) raw = raw.substring(1)
            if (raw.isNotEmpty()) parent.nodes += HtmlText(raw)
        }

        private fun closeTo(tag: String): Boolean {
            val idx = stack.indexOfLast { it.tag == tag }
            if (idx <= 0) return false
            // 单元格里多写的 </div> 之类关不到表格外面去，否则后面的正文会跑出容器
            if (tag !in TABLE_TAGS && stack.indexOfLast { it.tag == "table" || it.tag == "td" || it.tag == "th" } > idx) return false
            while (stack.size > idx) stack.removeAt(stack.size - 1)
            return true
        }

        private fun skipPastAngle(pos: Int): Int {
            if (pos < 0 || pos >= n) return n
            val gt = html.indexOf('>', pos)
            return if (gt < 0) n else gt + 1
        }
    }

    private fun isAsciiLetter(ch: Char): Boolean = ch in 'a'..'z' || ch in 'A'..'Z'

    private fun findRawTextEnd(html: String, tag: String, from: Int): Int {
        val endTag = "</$tag"
        var start = html.indexOf(endTag, from, ignoreCase = true)
        while (start >= 0) {
            val next = html.getOrNull(start + endTag.length)
            if (next == null || next == '>' || next == '/' || next.isWhitespace()) return start
            start = html.indexOf(endTag, start + endTag.length, ignoreCase = true)
        }
        return html.length
    }

    /** 从 [from] 起找标签的 `>`，跳过属性值里的。只有紧跟着 `=` 的引号才是值的开头，多出来的单个引号不算，不然会一直吃到文末。 */
    private fun findTagEnd(html: String, from: Int): Int {
        var k = from
        var quote: Char? = null
        var afterEquals = false
        while (k < html.length) {
            val ch = html[k]
            if (quote != null) {
                if (ch == quote) quote = null
            } else if (afterEquals && (ch == '"' || ch == '\'')) {
                quote = ch
            } else if (ch == '>') {
                return k
            }
            afterEquals = quote == null && (ch == '=' || afterEquals && ch.isWhitespace())
            k++
        }
        return html.length
    }

    private fun parseAttributes(src: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var k = 0
        val n = src.length
        while (k < n) {
            val start = skipAttrSeparators(src, k)
            if (start >= n) break
            val nameEnd = readAttrNameEnd(src, start)
            val name = src.substring(start, nameEnd).lowercase()
            var next = skipWhitespace(src, nameEnd)
            val value = if (next < n && src[next] == '=') {
                val (parsed, after) = readAttrValue(src, next + 1)
                next = after
                parsed
            } else {
                ""
            }
            if (name.isNotEmpty() && name !in out) out[name] = decodeEntities(value)
            k = if (next == start) start + 1 else next // 防御：没有前进就跳过一个字符
        }
        return out
    }

    private fun skipAttrSeparators(src: String, start: Int): Int {
        var k = start
        while (k < src.length && (src[k].isWhitespace() || src[k] == '/')) k++
        return k
    }

    private fun skipWhitespace(src: String, start: Int): Int {
        var k = start
        while (k < src.length && src[k].isWhitespace()) k++
        return k
    }

    private fun readAttrNameEnd(src: String, start: Int): Int {
        var k = start
        while (k < src.length && isAttrNameChar(src[k])) k++
        return k
    }

    private fun isAttrNameChar(ch: Char): Boolean =
        !ch.isWhitespace() && ch != '=' && ch != '/' && ch != '>'

    private fun readAttrValue(src: String, start: Int): Pair<String, Int> {
        val k = skipWhitespace(src, start)
        if (k >= src.length) return "" to src.length
        val first = src[k]
        return if (first == '"' || first == '\'') {
            val rawEnd = src.indexOf(first, k + 1)
            val end = if (rawEnd < 0) src.length else rawEnd
            src.substring(k + 1, end) to (end + 1).coerceAtMost(src.length)
        } else {
            val end = readUnquotedValueEnd(src, k)
            src.substring(k, end) to end
        }
    }

    private fun readUnquotedValueEnd(src: String, start: Int): Int {
        var k = start
        while (k < src.length && !src[k].isWhitespace()) k++
        return k
    }

    private val TABLE_TAGS = setOf("table", "thead", "tbody", "tfoot", "tr", "td", "th", "caption", "body", "html")

    private val NAMED_ENTITIES = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to "\u00A0",
        "ensp" to "\u2002", "emsp" to "\u2003", "thinsp" to "\u2009", "ldquo" to "\u201C", "rdquo" to "\u201D",
        "lsquo" to "\u2018", "rsquo" to "\u2019", "hellip" to "\u2026", "mdash" to "\u2014", "ndash" to "\u2013",
        "middot" to "\u00B7", "bull" to "\u2022", "copy" to "\u00A9", "reg" to "\u00AE", "trade" to "\u2122",
        "times" to "\u00D7", "divide" to "\u00F7", "deg" to "\u00B0", "plusmn" to "\u00B1", "laquo" to "\u00AB",
        "raquo" to "\u00BB", "yen" to "\u00A5", "euro" to "\u20AC", "pound" to "\u00A3", "cent" to "\u00A2",
        "sect" to "\u00A7", "para" to "\u00B6", "micro" to "\u00B5", "permil" to "\u2030", "prime" to "\u2032",
        "Prime" to "\u2033", "lsaquo" to "\u2039", "rsaquo" to "\u203A", "minus" to "\u2212", "infin" to "\u221E",
        "ne" to "\u2260", "approx" to "\u2248", "equiv" to "\u2261", "le" to "\u2264", "ge" to "\u2265",
        "rarr" to "\u2192", "larr" to "\u2190", "uarr" to "\u2191", "darr" to "\u2193",
        "frac14" to "\u00BC", "frac12" to "\u00BD", "frac34" to "\u00BE",
        "sup1" to "\u00B9", "sup2" to "\u00B2", "sup3" to "\u00B3",
        // 拉丁扩展字母（常见作者名如 Poincaré 等）
        "Agrave" to "\u00C0", "Aacute" to "\u00C1", "Acirc" to "\u00C2", "Atilde" to "\u00C3", "Auml" to "\u00C4",
        "Aring" to "\u00C5", "AElig" to "\u00C6", "Ccedil" to "\u00C7", "Egrave" to "\u00C8", "Eacute" to "\u00C9",
        "Ecirc" to "\u00CA", "Euml" to "\u00CB", "Igrave" to "\u00CC", "Iacute" to "\u00CD", "Icirc" to "\u00CE",
        "Iuml" to "\u00CF", "ETH" to "\u00D0", "Ntilde" to "\u00D1", "Ograve" to "\u00D2", "Oacute" to "\u00D3",
        "Ocirc" to "\u00D4", "Otilde" to "\u00D5", "Ouml" to "\u00D6", "Oslash" to "\u00D8", "Ugrave" to "\u00D9",
        "Uacute" to "\u00DA", "Ucirc" to "\u00DB", "Uuml" to "\u00DC", "Yacute" to "\u00DD", "THORN" to "\u00DE",
        "szlig" to "\u00DF",
        "agrave" to "\u00E0", "aacute" to "\u00E1", "acirc" to "\u00E2", "atilde" to "\u00E3", "auml" to "\u00E4",
        "aring" to "\u00E5", "aelig" to "\u00E6", "ccedil" to "\u00E7", "egrave" to "\u00E8", "eacute" to "\u00E9",
        "ecirc" to "\u00EA", "euml" to "\u00EB", "igrave" to "\u00EC", "iacute" to "\u00ED", "icirc" to "\u00EE",
        "iuml" to "\u00EF", "eth" to "\u00F0", "ntilde" to "\u00F1", "ograve" to "\u00F2", "oacute" to "\u00F3",
        "ocirc" to "\u00F4", "otilde" to "\u00F5", "ouml" to "\u00F6", "oslash" to "\u00F8", "ugrave" to "\u00F9",
        "uacute" to "\u00FA", "ucirc" to "\u00FB", "uuml" to "\u00FC", "yacute" to "\u00FD", "thorn" to "\u00FE",
        "yuml" to "\u00FF",
        // 希腊字母（常见理工教材标题）
        "Alpha" to "\u0391", "Beta" to "\u0392", "Gamma" to "\u0393", "Delta" to "\u0394", "Epsilon" to "\u0395",
        "Zeta" to "\u0396", "Eta" to "\u0397", "Theta" to "\u0398", "Iota" to "\u0399", "Kappa" to "\u039A",
        "Lambda" to "\u039B", "Mu" to "\u039C", "Nu" to "\u039D", "Xi" to "\u039E", "Omicron" to "\u039F",
        "Pi" to "\u03A0", "Rho" to "\u03A1", "Sigma" to "\u03A3", "Tau" to "\u03A4", "Upsilon" to "\u03A5",
        "Phi" to "\u03A6", "Chi" to "\u03A7", "Psi" to "\u03A8", "Omega" to "\u03A9",
        "alpha" to "\u03B1", "beta" to "\u03B2", "gamma" to "\u03B3", "delta" to "\u03B4", "epsilon" to "\u03B5",
        "zeta" to "\u03B6", "eta" to "\u03B7", "theta" to "\u03B8", "iota" to "\u03B9", "kappa" to "\u03BA",
        "lambda" to "\u03BB", "mu" to "\u03BC", "nu" to "\u03BD", "xi" to "\u03BE", "omicron" to "\u03BF",
        "pi" to "\u03C0", "rho" to "\u03C1", "sigmaf" to "\u03C2", "sigma" to "\u03C3", "tau" to "\u03C4",
        "upsilon" to "\u03C5", "phi" to "\u03C6", "chi" to "\u03C7", "psi" to "\u03C8", "omega" to "\u03C9",
    )

    /** 其余 HTML 4 实体，多是公式符号。必须带分号才认：`?a=1&sub=2` 这种网址不能被改掉。 */
    private val STRICT_ENTITIES = mapOf(
        "thetasym" to "\u03D1", "upsih" to "\u03D2", "piv" to "\u03D6",
        "forall" to "\u2200", "part" to "\u2202", "exist" to "\u2203", "empty" to "\u2205", "nabla" to "\u2207",
        "isin" to "\u2208", "notin" to "\u2209", "ni" to "\u220B", "prod" to "\u220F", "sum" to "\u2211",
        "lowast" to "\u2217", "radic" to "\u221A", "prop" to "\u221D", "ang" to "\u2220", "and" to "\u2227",
        "or" to "\u2228", "cap" to "\u2229", "cup" to "\u222A", "int" to "\u222B", "there4" to "\u2234",
        "sim" to "\u223C", "cong" to "\u2245", "asymp" to "\u2248", "sub" to "\u2282", "sup" to "\u2283",
        "nsub" to "\u2284", "sube" to "\u2286", "supe" to "\u2287", "oplus" to "\u2295", "otimes" to "\u2297",
        "perp" to "\u22A5", "sdot" to "\u22C5", "harr" to "\u2194", "crarr" to "\u21B5", "lArr" to "\u21D0",
        "uArr" to "\u21D1", "rArr" to "\u21D2", "dArr" to "\u21D3", "hArr" to "\u21D4",
        "lceil" to "\u2308", "rceil" to "\u2309", "lfloor" to "\u230A", "rfloor" to "\u230B",
        "lang" to "\u27E8", "rang" to "\u27E9", "loz" to "\u25CA", "spades" to "\u2660", "clubs" to "\u2663",
        "hearts" to "\u2665", "diams" to "\u2666", "oline" to "\u203E", "frasl" to "\u2044", "weierp" to "\u2118",
        "image" to "\u2111", "real" to "\u211C", "alefsym" to "\u2135",
        "iexcl" to "\u00A1", "curren" to "\u00A4", "brvbar" to "\u00A6", "uml" to "\u00A8", "ordf" to "\u00AA",
        "not" to "\u00AC", "shy" to "\u00AD", "macr" to "\u00AF", "acute" to "\u00B4", "cedil" to "\u00B8",
        "ordm" to "\u00BA", "iquest" to "\u00BF", "fnof" to "\u0192", "circ" to "\u02C6", "tilde" to "\u02DC",
        "OElig" to "\u0152", "oelig" to "\u0153", "Scaron" to "\u0160", "scaron" to "\u0161", "Yuml" to "\u0178",
        "zwnj" to "\u200C", "zwj" to "\u200D", "lrm" to "\u200E", "rlm" to "\u200F",
        "sbquo" to "\u201A", "bdquo" to "\u201E", "dagger" to "\u2020", "Dagger" to "\u2021",
    )

    private val ENTITY = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z][a-zA-Z0-9]{1,31});?")

    fun decodeEntities(s: String): String {
        if ('&' !in s) return s
        return ENTITY.replace(s) { m ->
            val body = m.groupValues[1]
            when {
                body.startsWith("#x") || body.startsWith("#X") -> codePoint(body.substring(2).toIntOrNull(16)) ?: m.value
                body.startsWith("#") -> codePoint(body.substring(1).toIntOrNull()) ?: m.value
                else -> NAMED_ENTITIES[body] ?: STRICT_ENTITIES[body]?.takeIf { m.value.endsWith(';') } ?: m.value
            }
        }
    }

    private fun codePoint(cp: Int?): String? {
        if (cp == null || cp <= 0 || cp > 0x10FFFF) return null
        return if (cp < 0x10000) {
            cp.toChar().toString()
        } else {
            val v = cp - 0x10000
            charArrayOf((0xD800 + (v shr 10)).toChar(), (0xDC00 + (v and 0x3FF)).toChar()).concatToString()
        }
    }
}
