// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.platform.synchronizedBlock
import io.ktor.http.decodeURLQueryComponent
import kotlin.io.encoding.Base64

/** OCR 识别客户端接口（纯 KMP，不绑定 OkHttp 或特定平台）。 */
interface AgentOcrClient {
    sealed interface Result {
        class Ok(val pages: List<String>) : Result
        class Failed(val reason: String) : Result
    }

    suspend fun recognize(fileName: String, bytes: ByteArray): Result
}

/** [text] 进工具结果；[images] 为 `data:image/jpeg;base64,...`，由调度循环交给模型看。 */
class KmpAgentDoc(val text: String, val images: List<String> = emptyList())

/** 文档读取参数：页码（或段号）、模式、PDF 单页续读偏移、PDF 检索词。 */
class KmpAgentDocOptions(
    val pages: String?,
    val mode: String = "auto",
    val textOffset: Int = 0,
    val query: String? = null,
)

/** 各平台后端只需提供 PDF 与图片两类解码能力；Office XML / 纯文本均在公共层完成。 */
interface KmpAgentDocBackend {
    suspend fun pdf(
        name: String,
        bytes: ByteArray,
        options: KmpAgentDocOptions,
        ocr: AgentOcrClient?,
        offlineOcr: Boolean,
    ): KmpAgentDoc

    fun image(name: String, bytes: ByteArray): KmpAgentDoc
}

/**
 * 纯 KMP 文档读取器，与 `data/.../AgentDocReader.kt` 保持一致的解析与返回格式。
 * - Office OpenXML (`.docx`/`.pptx`/`.xlsx`) 经 [BoundedZip] 有界内存解压。
 * - 老式 `.doc`/`.ppt`：当 `offlineOcr == true` 时绝不调用 [ocr]，明确返回 `needs_cloud_ocr`。
 * - 纯文本：优先 UTF-8，替换符过多时走注入的 [decodeGbk] 回落。
 */
object KmpAgentDocReader {
    private const val TEXT_CHARS = 6000
    private const val SLIDE_PAGE_LIMIT = 20
    private const val MAX_OCR_CACHE_ENTRIES = 64
    private const val MAX_ZIP_ENTRIES = 1024
    private const val MAX_ZIP_ENTRY_BYTES = 8L * 1024 * 1024
    private const val MAX_TOTAL_XML_BYTES = 16L * 1024 * 1024

    private val TEXT_EXTS = setOf(
        "txt", "md", "markdown", "csv", "json", "html", "htm", "xml", "tex",
        "py", "java", "c", "cpp", "h", "kt", "js", "m", "log",
    )
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val OCR_EXTS = setOf("doc", "ppt")
    private val SLIDE_INDEX_RE = Regex("""slide(\d+)\.xml""")
    private val SHEET_INDEX_RE = Regex("""sheet(\d+)\.xml""")
    private val XLSX_VALUE_RE = Regex("""<v>([^<]*)</v>""")
    private val FIRST_INT_RE = Regex("""\d+""")
    private val PAGE_SPLIT_RE = Regex("[,，、]")
    private val PAGE_RANGE_RE = Regex("""\s*(\d+)\s*(?:[-–—~到]\s*(\d+)\s*)?""")

    private val ocrCacheLock = Any()
    private val ocrCache = linkedMapOf<String, List<String>>()

    fun ext(name: String): String = name.substringAfterLast('.', "").lowercase()

    fun canRead(name: String): Boolean = ext(name).let {
        it in TEXT_EXTS || it in IMAGE_EXTS || it in OCR_EXTS || it in setOf("pdf", "docx", "pptx", "xlsx")
    }

    /** 与 `AgentDocumentPages.select` 保持完全一致的 1-based 页码选择语义。 */
    fun selectPages(raw: String?, total: Int, limit: Int, defaultCount: Int = 2): List<Int> {
        require(total > 0) { "文档没有页面" }
        if (raw.isNullOrBlank()) return (1..minOf(total, defaultCount, limit)).toList()
        val selected = linkedSetOf<Int>()
        raw.trim().split(PAGE_SPLIT_RE).forEach { part ->
            val match = requireNotNull(PAGE_RANGE_RE.matchEntire(part)) { "页码格式应为 5、3-5 或 1,3,7-8" }
            val start = requireNotNull(match.groupValues[1].toIntOrNull()) { "页码过大" }
            val end = if (match.groupValues[2].isEmpty()) start else requireNotNull(match.groupValues[2].toIntOrNull()) { "页码过大" }
            require(start in 1..total && end in start..total) { "页码需在 1-$total 内，且起始页不大于结束页" }
            require(end.toLong() - start + 1 <= limit) { "每次最多读取 $limit 页，请缩小范围" }
            for (page in start..end) {
                selected += page
                require(selected.size <= limit) { "每次最多读取 $limit 页，请缩小范围" }
            }
        }
        return selected.toList()
    }

    suspend fun read(
        backend: KmpAgentDocBackend,
        name: String,
        bytes: ByteArray,
        options: KmpAgentDocOptions,
        ocr: AgentOcrClient?,
        codec: BoundedZip.Codec,
        offlineOcr: Boolean = false,
        decodeGbk: (ByteArray) -> String? = { null },
        cachePrefix: String = "",
    ): KmpAgentDoc = when (ext(name)) {
        "pdf" -> backend.pdf(name, bytes, options, if (offlineOcr) null else ocr, offlineOcr)
        "docx" -> try {
            chunk(name, docxText(bytes, codec), options.pages)
        } catch (e: Exception) {
            KmpAgentDoc(ToolReply.failed("read_docx", e.message ?: "invalid_zip"))
        }
        "pptx" -> {
            val extracted = try {
                pptxSlides(bytes, codec)
            } catch (e: Exception) {
                return KmpAgentDoc(ToolReply.failed("read_pptx", e.message ?: "invalid_zip"))
            }
            slides(name, extracted, options.pages)
        }
        "xlsx" -> try {
            val sheet = xlsxText(bytes, codec)
            val notice = if (sheet.truncated) "【表格已截断】已达到文字读取上限，后续内容未读取，不能据此统计整张表。\n" else ""
            chunk(name, sheet.text, options.pages, notice)
        } catch (e: Exception) {
            KmpAgentDoc(ToolReply.failed("read_xlsx", e.message ?: "invalid_zip"))
        }
        in OCR_EXTS -> legacyOffice(name, bytes, options.pages, ocr, offlineOcr, cachePrefix)
        in IMAGE_EXTS -> backend.image(name, bytes)
        in TEXT_EXTS -> chunk(name, decodeText(bytes, decodeGbk), options.pages)
        else -> KmpAgentDoc("result: unsupported_type; file: $name; supported: pdf, doc(x), ppt(x), xlsx, 图片, 纯文本")
    }

    /** 同一份内容的 OCR 结果 LRU 缓存（最多 64 条），翻页、续读不重复计费。 */
    suspend fun cachedOcr(
        ocr: AgentOcrClient,
        key: String,
        name: String,
        bytes: ByteArray,
    ): AgentOcrClient.Result {
        synchronizedBlock(ocrCacheLock) {
            ocrCache.remove(key)?.also { ocrCache[key] = it }
        }?.let { return AgentOcrClient.Result.Ok(it) }
        return ocr.recognize(name, bytes).also { r ->
            if (r is AgentOcrClient.Result.Ok) {
                synchronizedBlock(ocrCacheLock) {
                    ocrCache.remove(key)
                    while (ocrCache.size >= MAX_OCR_CACHE_ENTRIES) {
                        ocrCache.remove(ocrCache.keys.first())
                    }
                    ocrCache[key] = r.pages
                }
            }
        }
    }

    internal fun clearOcrCache() {
        synchronizedBlock(ocrCacheLock) { ocrCache.clear() }
    }

    fun contentKey(bytes: ByteArray): String = "${bytes.size}:${bytes.contentHashCode()}"

    private suspend fun legacyOffice(
        name: String,
        bytes: ByteArray,
        pages: String?,
        ocr: AgentOcrClient?,
        offlineOcr: Boolean,
        cachePrefix: String,
    ): KmpAgentDoc {
        // 离线 OCR 模式下绝对不上传老式 doc/ppt，即使调用方误传了非空 ocr 客户端。
        if (offlineOcr) {
            return KmpAgentDoc(
                "result: needs_cloud_ocr; file: $name; 当前为「本机离线识别」，老式 doc/ppt 无法本机解析且未上传。" +
                    "请在小岱设置中将「扫描件识别方式」切换为「DeepSeek 云端识别」并配置 DeepSeek Key 后重试。",
            )
        }
        if (ocr == null) {
            return KmpAgentDoc(
                "result: needs_cloud_ocr; file: $name; 老式 doc/ppt 无法本机解析，" +
                    "请在小岱设置中选择「DeepSeek 云端识别」并配置 DeepSeek Key 后重试。",
            )
        }
        val key = if (cachePrefix.isEmpty()) contentKey(bytes) else "$cachePrefix:${contentKey(bytes)}"
        return when (val r = cachedOcr(ocr, key, name, bytes)) {
            is AgentOcrClient.Result.Failed -> KmpAgentDoc(ToolReply.failed("ocr", r.reason))
            is AgentOcrClient.Result.Ok ->
                if (ext(name) == "ppt") slides(name, r.pages, pages) else chunk(name, r.pages.joinToString("\n"), pages)
        }
    }

    private fun chunk(name: String, text: String, pages: String?, notice: String = ""): KmpAgentDoc {
        if (text.isBlank()) return KmpAgentDoc(notice + ToolReply.empty("text: $name"))
        val requested = FIRST_INT_RE.find(pages.orEmpty())?.value?.toIntOrNull() ?: 1
        val (part, parts, body) = agentTextChunk(text, requested, TEXT_CHARS)
        val more = if (part < parts) "\n…（共 $parts 段，这是第 $part 段；要看下一段带 pages=${part + 1}）" else ""
        return KmpAgentDoc("${notice}「$name」内容${if (parts > 1) "（第 $part/$parts 段）" else ""}：\n$body$more\n${ToolReply.EXTERNAL_DATA}")
    }

    private fun slides(name: String, slides: List<String>, pages: String?): KmpAgentDoc {
        if (slides.none { it.isNotBlank() }) return KmpAgentDoc(ToolReply.empty("slides: $name"))
        val r = selectPages(pages, slides.size, SLIDE_PAGE_LIMIT)
        val body = r.joinToString("\n") { "【第 $it 页】${slides[it - 1]}" }
        return KmpAgentDoc("「$name」幻灯片文字：\n$body\n共 ${slides.size} 页；本次页码：${r.joinToString(",")}\n${ToolReply.EXTERNAL_DATA}")
    }

    private fun pptxSlides(bytes: ByteArray, codec: BoundedZip.Codec): List<String> =
        zipEntries(bytes, codec) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { (n, _) -> SLIDE_INDEX_RE.find(n)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            .map { (_, xml) -> xmlTexts(xml, "a:t").joinToString(" ") }

    private fun docxText(bytes: ByteArray, codec: BoundedZip.Codec): String =
        zipEntries(bytes, codec) { it == "word/document.xml" }.firstOrNull()?.second
            ?.split("</w:p>")
            ?.map { p -> xmlTexts(p, "w:t").joinToString("") }
            ?.filter { it.isNotBlank() }
            ?.joinToString("\n")
            .orEmpty()

    internal data class XlsxText(val text: String, val truncated: Boolean)

    // 同一段共享文字可能被引用许多次。超限后只需判断未读部分是否全为空白。
    private class SheetCell(val text: String) {
        val lastContentIndex = text.indexOfLast { !it.isWhitespace() }
    }

    /** 一行一行读：同一行的单元格用制表符隔开，文本单元格（`t="s"`）里是共享字符串表的序号，要换成表里的字。 */
    internal fun xlsxText(bytes: ByteArray, codec: BoundedZip.Codec): XlsxText {
        val zip = OfficeZip(bytes, codec, strictUtf8 = true)
        val parts = workbookParts(zip)
        val shared = parts.strings?.let(zip::read).orEmpty()
            .let { xml -> XLSX_SI_RE.findAll(xml).map { SheetCell(xmlTexts(it.groupValues[1], "t").joinToString("")) }.toList() }
        val out = StringBuilder()
        var truncated = false
        for (name in parts.sheets) {
            // 即使提取文字已满，也要检查其余工作表是否可读，避免把缺页误报成文字超限。
            val xml = zip.read(name)
            val data = SHEET_DATA_RE.find(xml)
            require(WORKSHEET_RE.containsMatchIn(xml) && "</worksheet>" in xml && data != null &&
                (data.value.endsWith("/>") || "</sheetData>" in xml)) { "Excel 工作表内容无效" }
            if (!truncated) truncated = appendSheetRows(xml, shared, out, MAX_XLSX_TEXT_CHARS)
        }
        if (truncated && out.lastOrNull()?.isHighSurrogate() == true) out.setLength(out.length - 1)
        return XlsxText(out.toString(), truncated)
    }

    private data class WorkbookParts(val sheets: List<String>, val strings: String?)

    private const val WORKBOOK = "xl/workbook.xml"
    private const val WORKBOOK_RELS = "xl/_rels/workbook.xml.rels"
    private const val SHARED_STRINGS = "xl/sharedStrings.xml"
    private val WORKSHEET_RE = Regex("""<worksheet[\s>]""")
    private val SHEET_DATA_RE = Regex("""<sheetData(?:\s[^<>]*)?/?>""")
    private val SHARED_CELL_RE = Regex("""\st\s*=\s*(?:"s"|'s')""")
    private val XML_ATTRIBUTE_RE = Regex("""\s([\w.:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")

    /** 只提取工作簿索引中的指定标签，允许命名空间前缀、任意属性顺序和两种引号。 */
    private fun workbookTags(xml: String, tag: String): Sequence<Map<String, String>> =
        Regex("""<!--.*?-->|<(?:[\w.-]+:)?$tag(?=[\s/>])([^<]*)>""", RegexOption.DOT_MATCHES_ALL)
            .findAll(xml).mapNotNull { match ->
                val attrs = match.groups[1]?.value ?: return@mapNotNull null
                XML_ATTRIBUTE_RE.findAll(attrs).associate {
                    it.groupValues[1] to unescape(it.groups[2]?.value ?: it.groupValues[3])
                }
            }

    /** 依据工作簿中 sheet 的顺序关联部件；ZIP 顺序、工作表文件名和 sheetId 都不表示页序。 */
    private fun workbookParts(zip: OfficeZip): WorkbookParts {
        val defaultStrings = SHARED_STRINGS.takeIf { it in zip.names }
        // 兼容只打包了工作表的精简文件；索引缺了一半或损坏时不能回退猜文件名。
        if (WORKBOOK !in zip.names && WORKBOOK_RELS !in zip.names) {
            val sheets = zip.names.filter { it.startsWith("xl/worksheets/") && it.endsWith(".xml", ignoreCase = true) }
                .sortedBy { SHEET_INDEX_RE.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            require(sheets.isNotEmpty()) { "Excel 工作表缺失" }
            return WorkbookParts(sheets, defaultStrings)
        }
        val ids = linkedSetOf<String>()
        for (sheet in workbookTags(zip.read(WORKBOOK), "sheet")) {
            val id = sheet.entries.singleOrNull { it.key.endsWith(":id") }?.value
            require(!id.isNullOrBlank() && ids.size < MAX_ZIP_ENTRIES && ids.add(id)) { "Excel 工作表索引无效" }
        }
        require(ids.isNotEmpty()) { "Excel 工作表索引为空" }
        val targets = mutableMapOf<String, String?>()
        var strings: String? = null
        for (rel in workbookTags(zip.read(WORKBOOK_RELS), "Relationship")) {
            val id = rel["Id"] ?: continue
            val type = rel["Type"]?.substringAfterLast('/')
            if (id in ids) {
                require(id !in targets) { "Excel 工作表关系重复" }
                targets[id] = when (type) {
                    "worksheet" -> workbookTarget(rel, zip.names)
                    "chartsheet" -> null // 图表页没有单元格。
                    else -> error("不支持的 Excel 工作表类型")
                }
            } else if (type == "sharedStrings") {
                require(strings == null) { "Excel 共享字符串表重复" }
                strings = workbookTarget(rel, zip.names)
            }
        }
        require(targets.size == ids.size) { "Excel 工作表关系缺失" }
        val sheets = ids.mapNotNull { targets[it] }
        require(sheets.distinct().size == sheets.size) { "Excel 工作表路径重复" }
        return WorkbookParts(sheets, strings ?: defaultStrings)
    }

    /** Target 相对 xl/workbook.xml，也可以从包根起算；只读包内文件。 */
    private fun workbookTarget(rel: Map<String, String>, names: Set<String>): String {
        val target = rel["Target"].orEmpty()
        require((rel["TargetMode"] ?: "Internal") == "Internal" && target.isNotBlank() &&
            ':' !in target && '\\' !in target && !target.startsWith("//")) { "Excel 引用不是包内路径" }
        // ZIP32 文件名最多 65535 字节，URI 百分号编码至多扩展三倍。
        require(target.length <= 3 * 65535) { "Excel 引用路径过长" }
        val path = mutableListOf<String>()
        if (!target.startsWith('/')) path.add("xl")
        for (segment in target.removePrefix("/").splitToSequence('/')) {
            when (segment) {
                "." -> Unit
                ".." -> {
                    require(path.isNotEmpty()) { "Excel 引用超出包目录" }
                    path.removeAt(path.lastIndex)
                }
                else -> {
                    require(segment.isNotEmpty()) { "Excel 引用路径无效" }
                    path.add(segment)
                }
            }
        }
        val name = path.joinToString("/")
        if (name in names) return name
        val decoded = name.decodeURLQueryComponent(plusIsSpace = false)
        require(decoded in names) { "Excel 引用的部件缺失" }
        return decoded
    }

    private const val MAX_XLSX_TEXT_CHARS = 2 * 1024 * 1024
    private val XLSX_SI_RE = Regex("""<si(?:\s[^>]*)?>(.*?)</si>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_ROW_RE = Regex("""<row(?:\s[^>]*)?>(.*?)</row>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_CELL_RE = Regex("""<c(\s[^>]*?)?(?:/>|>(.*?)</c>)""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_REF_RE = Regex("""\br="([A-Z]{1,3})\d+"""")

    /** 只有确实省略了非空内容才返回 true。刚好写满时，后续空行、空表不算截断。 */
    private fun appendSheetRows(xml: String, shared: List<SheetCell>, out: StringBuilder, limit: Int): Boolean {
        val rowBuf = StringBuilder()
        for (row in XLSX_ROW_RE.findAll(xml)) {
            val remaining = (limit - out.length - if (out.isEmpty()) 0 else 1).coerceAtLeast(0)
            val truncated = appendSheetRow(row.groupValues[1], shared, rowBuf, remaining)
            while (rowBuf.isNotEmpty() && rowBuf.last().isWhitespace()) rowBuf.setLength(rowBuf.length - 1)
            if (rowBuf.isNotEmpty()) {
                if (out.isNotEmpty()) out.append('\n')
                out.append(rowBuf)
            }
            if (truncated) return true
        }
        return false
    }

    private fun appendSheetRow(rowXml: String, shared: List<SheetCell>, rowBuf: StringBuilder, remaining: Int): Boolean {
        rowBuf.setLength(0)
        var columnCount = 0
        for (cell in XLSX_CELL_RE.findAll(rowXml)) {
            val attrs = cell.groupValues[1]
            // 缺失的单元格也占一列。补位和单元格文字共用剩余额度。
            val column = XLSX_REF_RE.find(attrs)?.groupValues?.get(1)?.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
            val index = (column?.minus(1) ?: columnCount).coerceAtLeast(columnCount)
            val tabs = index - (columnCount - 1).coerceAtLeast(0)
            repeat(minOf(tabs, remaining - rowBuf.length)) { rowBuf.append('\t') }
            columnCount = index + 1
            val value = sheetCell(attrs, cell.groupValues[2], shared)
            val take = minOf(value.text.length, remaining - rowBuf.length)
            rowBuf.append(value.text, 0, take)
            if (value.lastContentIndex >= take) return true
        }
        return false
    }

    private fun sheetCell(attrs: String, body: String, shared: List<SheetCell>): SheetCell {
        val value = XLSX_VALUE_RE.find(body)?.groupValues?.get(1)?.let(::unescape)
        if (SHARED_CELL_RE.containsMatchIn(attrs) && !value.isNullOrBlank()) {
            return requireNotNull(value.toIntOrNull()?.let(shared::getOrNull)) { "Excel 共享字符串引用无效" }
        }
        return SheetCell(value ?: xmlTexts(body, "t").joinToString(""))
    }

    private fun zipEntries(
        bytes: ByteArray,
        codec: BoundedZip.Codec,
        want: (String) -> Boolean,
    ): List<Pair<String, String>> {
        val zip = OfficeZip(bytes, codec)
        return zip.names.filter { !it.endsWith('/') && want(it) }.map { it to zip.read(it) }
    }

    /** 元数据和内容共用解压预算，不能分两次读取各算一次上限。 */
    private class OfficeZip(bytes: ByteArray, codec: BoundedZip.Codec, private val strictUtf8: Boolean = false) {
        private val zip = BoundedZip(bytes, MAX_ZIP_ENTRIES, MAX_ZIP_ENTRY_BYTES, codec)
        val names = zip.names.toSet()
        private var totalBytes = 0L

        fun read(name: String): String {
            require(name in names && !name.endsWith('/')) { "文档引用的部件缺失" }
            val expected = zip.size(name)
            totalBytes += expected
            require(totalBytes <= MAX_TOTAL_XML_BYTES) { "文档解压体积超限" }
            val data = ByteArray(expected)
            var offset = 0
            zip.read(name) { chunk, count ->
                chunk.copyInto(data, offset, 0, count)
                offset += count
            }
            return data.decodeToString(0, offset, throwOnInvalidSequence = strictUtf8)
        }
    }

    private fun xmlTexts(xml: String, tag: String): List<String> =
        Regex("""<$tag(?:\s[^>]*)?>([^<]*)</$tag>""").findAll(xml).map { unescape(it.groupValues[1]) }.toList()

    private fun unescape(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    /** UTF-8 解出来乱码（替换符多）就用 [decodeGbk] 再解一次：老课件常是 GBK。 */
    internal fun decodeText(bytes: ByteArray, decodeGbk: (ByteArray) -> String?): String {
        val utf8 = bytes.decodeToString()
        if (utf8.count { it == '\uFFFD' } <= utf8.length / 200) return utf8
        return runCatching { decodeGbk(bytes) }.getOrNull() ?: utf8
    }

    /** 图片文档：[jpeg] 是已缩放压缩好的 JPEG 字节，失败传 null。 */
    fun imageDoc(name: String, jpeg: ByteArray?): KmpAgentDoc =
        if (jpeg == null) KmpAgentDoc(ToolReply.failed("read_image", "decode"))
        else KmpAgentDoc("「$name」是图片，在下一条消息里", listOf(dataUrl(jpeg)))

    fun dataUrl(jpeg: ByteArray): String = "data:image/jpeg;base64," + Base64.encode(jpeg)
}
