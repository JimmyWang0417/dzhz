// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.CasLoginPages
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.JwxtSite
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.casPlainUrl
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import kotlin.time.Clock

/** 共用帆软报表的初始化、隐藏字段回交、分页和表格解析。 */
internal class JwxtTextbookReport(private val transport: JwxtTransport) {
    private val report = JwxtEndpoint.REPORT.url
    private val headers = mapOf("Referer" to "$report?__cumulatepagenumber__=false")

    suspend fun load(studentId: String, term: String): List<TextbookItem> {
        require(studentId.isNotBlank() && studentId.all { it.isLetterOrDigit() || it == '-' || it == '_' })
        JwxtScheduleParser.requireTermCode(term)
        val spec = "{'xh':'$studentId','xnxqdm':'$term','reportlet':'jcgl/wdjc.cpt'}"
        val fields = listOf("reportlets" to "[$spec]", "__cumulatepagenumber__" to "false")
        var html = transport.send(report, fields, headers)
        if ("submitForm" in html && ".submit()" in html) {
            val form = HtmlDom.parseDocument(html).tags("form").singleOrNull { it.attr("name") == "submitForm" }
                ?: error("教材报表表单异常")
            val url = requireNotNull(submitUrl(form.attr("action").trim())) { "教材报表回交地址异常" }
            require(url.substringBefore('?') == report && url.none { it.isISOControl() || it == '\\' }) {
                "教材报表回交地址异常"
            }
            val hidden = form.tags("input").filter {
                it.attr("type").equals("hidden", true) && it.attr("name").isNotEmpty()
            }.map { it.attr("name") to it.attr("value") }
            check(hidden.isNotEmpty()) { "教材报表表单缺少参数" }
            html = transport.send(url, hidden, headers)
        }
        checkInitPage(html)
        val inline = parseTextbookTable(html)
        if (inline.isNotEmpty()) return inline
        val id = extractFrSessionId(html) ?: error("教材报表初始化失败（未获取到会话ID），请重试")
        val first = page(id, 1)
        val total = extractTotalPages(first)
        val result = parseTextbookTable(first).toMutableList()
        for (number in 2..total) result.addAll(parseTextbookTable(page(id, number)))
        return result
    }

    /** 页面让交到哪就交到哪，只要还是教务系统；经网关改写过的先还原，明文的升到 https。 */
    internal fun submitUrl(action: String): String? {
        val full = when {
            action.startsWith("http://", true) || action.startsWith("https://", true) -> action
            action.startsWith("/") -> JwxtSite.ORIGIN + action
            action.isEmpty() || action.startsWith("?") -> report + action
            else -> report.substringBeforeLast('/') + "/" + action
        }
        val plain = casUrlOrNull(full)?.let(::casPlainUrl) ?: return null
        if (plain.host != casUrlOrNull(JwxtSite.ORIGIN)?.host) return null
        return plain.toString().replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://").substringBefore('#')
    }

    private suspend fun page(id: String, number: Int): String {
        val now = Clock.System.now().toEpochMilliseconds()
        val url = "$report?_=$now&__boxModel__=true&op=page_content&sessionID=$id&pn=$number"
        return transport.send(url, null, mapOf(CasRequest.AJAX_HEADER, "Referer" to report))
            .also(::checkContentPage)
    }

    private fun checkInitPage(html: String) {
        if ("openplatform" in html || "login" in html && "SessionMgr" !in html) throw AuthExpiredException("教材报表")
        checkFrError(html)
    }

    private fun checkContentPage(html: String) {
        // 分页内容可能包含名为 login 的教材标题，只用登录页特征判定会话失效。
        if ("openplatform" in html || CasLoginPages.isAuthFailureResponse(html)) throw AuthExpiredException("教材报表")
        checkFrError(html)
    }

    private fun checkFrError(html: String) {
        if ("FR-Engine_Error" in html || "error_iframe" in html || "出错页面" in html) {
            throw RuntimeException("教务服务器报表异常：${extractFrErrorMessage(html)}")
        }
    }

    private fun HtmlElement.tags(vararg names: String) = elements().filter { it.tag in names }.toList()

    private fun extractFrSessionId(html: String): String? {
        // 优先匹配 FR.SessionMgr.register('sessionId', ...)
        val registerPattern = Regex("""FR\.SessionMgr\.register\(\s*['"](\d+)['"]""", RegexOption.IGNORE_CASE)
        registerPattern.find(html)?.let { return it.groupValues[1] }

        // 备选：匹配 sessionID=xxx
        val sessionIdPattern = Regex("""sessionID=(\d+)""", RegexOption.IGNORE_CASE)
        sessionIdPattern.find(html)?.let { return it.groupValues[1] }

        // 备选2：currentSessionID='xxx'
        val currentPattern = Regex("""currentSessionID\s*=\s*['"](\d+)['"]""")
        currentPattern.find(html)?.let { return it.groupValues[1] }

        return null
    }

    /** 从 FineReport 错误页面提取服务器端错误信息 */
    private fun extractFrErrorMessage(html: String): String {
        // FineReport 错误页将错误信息编码为 Unicode 转义 [XXXX] 形式
        // 例: [9519][8bef][4ee3][7801]:1301 → 错误代码:1301
        val messagePattern = Regex("""value='((?:\[\w{4}]|[^'])+)'""")
        val matches = messagePattern.findAll(html).toList()
        for (m in matches) {
            val raw = m.groupValues[1]
            if (raw.contains("[") && raw.length > 10) {
                // 解码 Unicode 转义
                val decoded = raw.replace(Regex("""\[([0-9a-fA-F]{4})]""")) { mr ->
                    mr.groupValues[1].toInt(16).toChar().toString()
                }
                // 提取关键信息（错误代码 + 简短描述）
                val brief = decoded.take(200)
                    .replace("java.lang.RuntimeException:", "")
                    .replace("java.sql.SQLException:", "")
                    .trim()
                if (brief.isNotBlank()) return brief
            }
        }
        // 回退：从 title 提取
        if (html.contains("出错页面")) return "服务器报表引擎出错，请稍后重试"
        return "未知服务器错误"
    }

    private fun extractTotalPages(html: String): Int {
        val pattern = Regex("""FR\._p\.reportTotalPage\s*=\s*(\d+)""")
        return pattern.find(html)?.groupValues?.get(1)?.toIntOrNull() ?: 1
    }

    private fun parseTextbookTable(html: String): List<TextbookItem> {
        val doc = HtmlDom.parseDocument(html)
        val tables = doc.tags("table")

        // ── 策略1: 标准 <table> 解析 ──
        if (tables.isNotEmpty()) {
            val dataTable = tables.maxByOrNull { it.tags("tr").size } ?: return emptyList()
            val rows = dataTable.tags("tr")

            if (rows.size >= 2) {
                val result = parseTableRows(rows)
                if (result.isNotEmpty()) return result
            }
        }

        // ── 策略2: FineReport div 绝对定位解析 ──
        // FineReport 新版用 <div style="position:absolute;..."> 渲染单元格
        val textDivs = doc.tags("div").filter { it.attr("style").contains("position", ignoreCase = true) }
            .filter { it.children().isEmpty() || it.selectFirst("span") != null }
            .mapNotNull { div ->
                val style = div.attr("style")
                val left = Regex("""left\s*:\s*(\d+(?:\.\d+)?)""").find(style)?.groupValues?.get(1)?.toFloatOrNull()
                val top = Regex("""top\s*:\s*(\d+(?:\.\d+)?)""").find(style)?.groupValues?.get(1)?.toFloatOrNull()
                val text = div.text().trim()
                if (left != null && top != null && text.isNotBlank()) Triple(left, top, text) else null
            }

        if (textDivs.isNotEmpty()) {
            val result = parseDivBasedReport(textDivs)
            if (result.isNotEmpty()) return result
        }

        return emptyList()
    }

    /** 从 <tr> 行列表中解析教材（原有逻辑） */
    private fun parseTableRows(rows: List<HtmlElement>): List<TextbookItem> {
        var headerRowIndex = -1
        val colMap = mutableMapOf<String, Int>()

        for (ri in rows.indices) {
            val cells = rows[ri].tags("td", "th").map { it.text().trim() }
            if (cells.size >= 3 && cells.any { "课程" in it } && cells.any { "书名" in it || "教材" in it || "ISBN" in it.uppercase() }) {
                headerRowIndex = ri
                cells.forEachIndexed { index, header ->
                    mapHeaderColumn(header, index, colMap)
                }
                break
            }
        }

        if (headerRowIndex == -1) {
            for (ri in rows.indices) {
                val cells = rows[ri].tags("td", "th").map { it.text().trim() }
                if (cells.size >= 4 && cells.count { it.isNotBlank() } >= 4) {
                    headerRowIndex = ri
                    if (cells.size >= 8) {
                        colMap["course"] = 1; colMap["textbook"] = 3; colMap["isbn"] = 4
                        colMap["author"] = 5; colMap["edition"] = 6; colMap["publisher"] = 7
                    } else {
                        colMap["course"] = 0; colMap["textbook"] = 1
                        if (cells.size > 2) colMap["author"] = 2
                        if (cells.size > 3) colMap["publisher"] = 3
                        if (cells.size > 4) colMap["isbn"] = 4
                    }
                    break
                }
            }
        }

        if (headerRowIndex == -1) {
            return emptyList()
        }

        return extractTextbooksFromRows(rows, headerRowIndex, colMap)
    }

    /** 从 div 绝对定位渲染的单元格中解析教材 */
    private fun parseDivBasedReport(cells: List<Triple<Float, Float, String>>): List<TextbookItem> {
        val rows = groupDivCellsByRow(cells)
        if (rows.size < 2) return emptyList()

        val colMap = mutableMapOf<String, Int>()
        val headerRowIndex = findDivHeaderRow(rows, colMap)
        if (headerRowIndex == -1) return emptyList()

        return rows.drop(headerRowIndex + 1).mapNotNull { textbookFromRow(it, colMap) }
    }

    private fun groupDivCellsByRow(cells: List<Triple<Float, Float, String>>): List<List<String>> {
        val sortedByY = cells.sortedBy { it.second }
        val rows = mutableListOf<MutableList<Pair<Float, String>>>() // [(x, text)]
        var currentRowY = -1f
        var currentRow = mutableListOf<Pair<Float, String>>()

        for ((x, y, text) in sortedByY) {
            if (currentRowY < 0 || kotlin.math.abs(y - currentRowY) > 3f) {
                if (currentRow.isNotEmpty()) rows.add(currentRow)
                currentRow = mutableListOf()
                currentRowY = y
            }
            currentRow.add(x to text)
        }
        if (currentRow.isNotEmpty()) rows.add(currentRow)
        return rows.map { row -> row.sortedBy { it.first }.map { it.second } }
    }

    private fun findDivHeaderRow(rows: List<List<String>>, colMap: MutableMap<String, Int>): Int {
        for (ri in rows.indices) {
            val texts = rows[ri]
            if (isTextbookHeaderRow(texts)) {
                texts.forEachIndexed { index, header -> mapHeaderColumn(header, index, colMap) }
                return ri
            }
        }
        return -1
    }

    private fun isTextbookHeaderRow(texts: List<String>): Boolean =
        texts.size >= 3 &&
            texts.any { "课程" in it } &&
            texts.any { "书名" in it || "教材" in it || "ISBN" in it.uppercase() }

    private fun textbookFromRow(texts: List<String>, colMap: Map<String, Int>): TextbookItem? {
        if (texts.isEmpty() || texts.all { it.isBlank() }) return null
        fun col(key: String): String = colMap[key]?.let { texts.getOrNull(it) } ?: ""
        val courseName = col("course")
        val textbookName = col("textbook")
        if (courseName.isBlank() && textbookName.isBlank()) return null
        return TextbookItem(
            courseName = courseName,
            textbookName = textbookName,
            author = col("author"),
            publisher = col("publisher"),
            isbn = col("isbn"),
            price = col("price"),
            edition = col("edition"),
            courseCode = col("courseCode"),
        )
    }

    /** 列头关键词映射 */
    private fun mapHeaderColumn(header: String, index: Int, colMap: MutableMap<String, Int>) {
        when {
            // 课程号要排在课程名前面判：「课程号」同时含"课程"，先判名会把它吃掉。
            header == "课程号" || ("课程" in header && "号" in header) ||
                "课程代码" in header || "课程编号" in header -> colMap["courseCode"] = index
            header == "课程名" || ("课程" in header && "名" in header && "号" !in header) -> colMap["course"] = index
            header == "书名" || "教材名" in header || ("教材" in header && "名" in header) -> colMap["textbook"] = index
            "主编" in header || "作者" in header || "编者" in header -> colMap["author"] = index
            "出版社" in header || ("出版" in header && "社" in header) -> colMap["publisher"] = index
            "ISBN" in header.uppercase() || "书号" in header -> colMap["isbn"] = index
            "价" in header || "定价" in header -> colMap["price"] = index
            "版次" in header || "版本" in header -> colMap["edition"] = index
        }
    }

    /** 从 table 的行中提取教材条目 */
    private fun extractTextbooksFromRows(rows: List<HtmlElement>, headerRowIndex: Int, colMap: Map<String, Int>): List<TextbookItem> {
        val textbooks = mutableListOf<TextbookItem>()
        for (i in headerRowIndex + 1 until rows.size) {
            val cells = rows[i].tags("td", "th").map { it.text().trim() }
            textbookFromRow(cells, colMap)?.let(textbooks::add)
        }
        return textbooks
    }
}
