// l10n-ignore-file: LLM agent tool output protocol text
package com.xjtu.toolbox.agent

import java.util.zip.ZipInputStream

/** 文档在本机提取文字；PDF 见 [AgentPdfReader]，老式 doc/ppt 和扫描页交给 DeepSeek OCR（有 Key 时）。 */
object AgentDocReader {

    /** [text] 进工具结果；[images] 由调度循环随后作为一条 user 消息交给模型看。 */
    class Doc(val text: String, val images: List<String> = emptyList())

    /** 工具参数：页码（或段号）、模式、PDF 单页续读偏移、PDF 检索词。 */
    class Options(val pages: String?, val mode: String = "auto", val textOffset: Int = 0, val query: String? = null)

    private const val TEXT_CHARS = 6000

    private val TEXT_EXTS = setOf("txt", "md", "markdown", "csv", "json", "html", "htm", "xml", "tex", "py", "java", "c", "cpp", "h", "kt", "js", "m", "log")
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")
    private val OCR_EXTS = setOf("doc", "ppt")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun canRead(name: String): Boolean = ext(name).let {
        it in TEXT_EXTS || it in IMAGE_EXTS || it in OCR_EXTS || it in setOf("pdf", "docx", "pptx", "xlsx")
    }

    suspend fun read(backend: AgentDocBackend, name: String, bytes: ByteArray, options: Options, ocr: DeepSeekOcr?): Doc = when (ext(name)) {
        "pdf" -> backend.pdf(name, bytes, options, ocr)
        "docx" -> chunk(name, docxText(bytes), options.pages)
        "pptx" -> slides(name, pptxSlides(bytes), options.pages)
        "xlsx" -> chunk(name, xlsxText(bytes), options.pages)
        in OCR_EXTS -> legacyOffice(name, bytes, options.pages, ocr)
        in IMAGE_EXTS -> backend.image(name, bytes)
        in TEXT_EXTS -> chunk(name, decodeText(bytes), options.pages)
        else -> Doc("result: unsupported_type; file: $name; supported: pdf, doc(x), ppt(x), xlsx, 图片, 纯文本")
    }

    /** docx、pptx、xlsx 的全部文字，不分段；别的类型和读不出文字的返回 null。 */
    fun officeText(name: String, bytes: ByteArray): String? = when (ext(name)) {
        "docx" -> docxText(bytes)
        "pptx" -> pptxSlides(bytes).takeIf { slides -> slides.any { it.isNotBlank() } }
            ?.withIndex()?.joinToString("\n") { (i, text) -> "【第 ${i + 1} 页】$text" }
        "xlsx" -> xlsxText(bytes)
        else -> null
    }?.takeIf { it.isNotBlank() }

    /** 同一份内容的 OCR 结果缓存，翻页、续读不重复计费。 */
    private val ocrCache = object : LinkedHashMap<String, List<String>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<String>>) = size > 64
    }

    suspend fun cachedOcr(ocr: DeepSeekOcr, key: String, name: String, bytes: ByteArray): DeepSeekOcr.Result {
        synchronized(ocrCache) { ocrCache[key] }?.let { return DeepSeekOcr.Result.Ok(it) }
        return ocr.recognize(name, bytes).also { r ->
            if (r is DeepSeekOcr.Result.Ok) synchronized(ocrCache) { ocrCache[key] = r.pages }
        }
    }

    fun contentKey(bytes: ByteArray) = "${bytes.size}:${bytes.contentHashCode()}"

    private suspend fun legacyOffice(name: String, bytes: ByteArray, pages: String?, ocr: DeepSeekOcr?): Doc {
        if (ocr == null) return Doc("result: needs_ocr; file: $name; 老式 doc/ppt 要在设置里开联网搜索（DeepSeek Key）才能识别")
        return when (val r = cachedOcr(ocr, contentKey(bytes), name, bytes)) {
            is DeepSeekOcr.Result.Failed -> Doc(ToolReply.failed("ocr", r.reason))
            is DeepSeekOcr.Result.Ok ->
                if (ext(name) == "ppt") slides(name, r.pages, pages) else chunk(name, r.pages.joinToString("\n"), pages)
        }
    }

    private fun chunk(name: String, text: String, pages: String?): Doc {
        if (text.isBlank()) return Doc(ToolReply.empty("text: $name"))
        val parts = (text.length + TEXT_CHARS - 1) / TEXT_CHARS
        val part = (Regex("""\d+""").find(pages.orEmpty())?.value?.toIntOrNull() ?: 1).coerceIn(1, parts)
        val body = text.substring((part - 1) * TEXT_CHARS, minOf(text.length, part * TEXT_CHARS))
        val more = if (part < parts) "\n…（共 $parts 段，这是第 $part 段；要看下一段带 pages=${part + 1}）" else ""
        return Doc("「$name」内容${if (parts > 1) "（第 $part/$parts 段）" else ""}：\n$body$more\n${ToolReply.EXTERNAL_DATA}")
    }

    private fun slides(name: String, slides: List<String>, pages: String?): Doc {
        if (slides.none { it.isNotBlank() }) return Doc(ToolReply.empty("slides: $name"))
        val r = AgentDocumentPages.select(pages, slides.size, 20)
        val body = r.joinToString("\n") { "【第 $it 页】${slides[it - 1]}" }
        return Doc("「$name」幻灯片文字：\n$body\n共 ${slides.size} 页；本次页码：${r.joinToString(",")}\n${ToolReply.EXTERNAL_DATA}")
    }

    /** 按放映顺序。调整过顺序的演示文稿，文件名里的编号和放映顺序对不上；索引读不出时才按编号排。 */
    private fun pptxSlides(bytes: ByteArray): List<String> {
        val parts = zipEntries(bytes) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") || it == PRESENTATION || it == PRESENTATION_RELS }.toMap()
        val slides = parts - PRESENTATION - PRESENTATION_RELS
        val targets = Regex("""<Relationship\s[^>]*>""").findAll(parts[PRESENTATION_RELS].orEmpty())
            .associate { xmlAttribute(it.value, "Id") to xmlAttribute(it.value, "Target") }
        val shown = Regex("""<p:sldId\s[^>]*>""").findAll(parts[PRESENTATION].orEmpty())
            .mapNotNull { targets[xmlAttribute(it.value, "r:id")] }
            .map { if (it.startsWith("/")) it.drop(1) else "ppt/$it" }
            .filter { it in slides }.distinct().toList()
        val names = shown.ifEmpty {
            slides.keys.sortedBy { Regex("""slide(\d+)\.xml""").find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
        }
        return names.map { xmlTexts(slides.getValue(it), "a:t").joinToString(" ") }
    }

    private const val PRESENTATION = "ppt/presentation.xml"
    private const val PRESENTATION_RELS = "ppt/_rels/presentation.xml.rels"

    private fun xmlAttribute(tag: String, name: String): String? = Regex("""\s$name="([^"]*)"""").find(tag)?.groupValues?.get(1)

    private fun docxText(bytes: ByteArray): String =
        zipEntries(bytes) { it == "word/document.xml" }.firstOrNull()?.second
            ?.split("</w:p>")
            ?.map { p -> xmlTexts(p, "w:t").joinToString("") }
            ?.filter { it.isNotBlank() }
            ?.joinToString("\n")
            .orEmpty()

    /** 一行一行读：同一行的单元格用制表符隔开，文本单元格（`t="s"`）里是共享字符串表的序号，要换成表里的字。 */
    internal fun xlsxText(bytes: ByteArray): String {
        val parts = zipEntries(bytes) { it == "xl/sharedStrings.xml" || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) }
        val shared = parts.firstOrNull { it.first == "xl/sharedStrings.xml" }?.second.orEmpty()
            .let { xml -> Regex("""<si(?:\s[^>]*)?>(.*?)</si>""", RegexOption.DOT_MATCHES_ALL).findAll(xml).map { xmlTexts(it.groupValues[1], "t").joinToString("") }.toList() }
        return parts.filter { it.first != "xl/sharedStrings.xml" }
            .sortedBy { (name, _) -> Regex("""sheet(\d+)\.xml""").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            .joinToString("\n") { (_, xml) -> sheetRows(xml, shared) }
    }

    private val XLSX_ROW = Regex("""<row(?:\s[^>]*)?>(.*?)</row>""", RegexOption.DOT_MATCHES_ALL)
    private val XLSX_CELL = Regex("""<c(\s[^>]*?)?(?:/>|>(.*?)</c>)""", RegexOption.DOT_MATCHES_ALL)

    private val XLSX_REF = Regex("""\br="([A-Z]{1,3})\d+"""")

    private fun sheetRows(xml: String, shared: List<String>): String = XLSX_ROW.findAll(xml).map { row ->
        val cells = mutableListOf<String>()
        XLSX_CELL.findAll(row.groupValues[1]).forEach { cell ->
            // 空单元格在文件里常常整个不写，按 r="C2" 的列号补上空位，后面的列才不会往前挪
            val column = XLSX_REF.find(cell.groupValues[1])?.groupValues?.get(1)?.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
            while (column != null && cells.size < column - 1) cells += ""
            val body = cell.groupValues[2]
            val value = Regex("""<v>([^<]*)</v>""").find(body)?.groupValues?.get(1)?.let(::unescape)
            cells += if ("t=\"s\"" in cell.groupValues[1]) value?.toIntOrNull()?.let(shared::getOrNull).orEmpty()
            else value ?: xmlTexts(body, "t").joinToString("")
        }
        cells.joinToString("\t").trimEnd()
    }.filter { it.isNotBlank() }.joinToString("\n")

    /** 压缩包可以很小、解开却极大：一边解一边数，超过上限就停，不等它占满内存。 */
    private const val MAX_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_TOTAL_BYTES = 32 * 1024 * 1024

    private fun readBounded(zip: ZipInputStream, limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) return out.toByteArray()
            check(out.size() + count <= limit) { "文档解压后过大，未读取" }
            out.write(buffer, 0, count)
        }
    }

    private fun zipEntries(bytes: ByteArray, want: (String) -> Boolean): List<Pair<String, String>> {
        val out = mutableListOf<Pair<String, String>>()
        var left = MAX_TOTAL_BYTES
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory || !want(e.name)) continue
                val content = readBounded(zip, minOf(MAX_ENTRY_BYTES, left))
                left -= content.size
                out += e.name to content.toString(Charsets.UTF_8)
            }
        }
        return out
    }

    private fun xmlTexts(xml: String, tag: String): List<String> =
        Regex("""<$tag(?:\s[^>]*)?>([^<]*)</$tag>""").findAll(xml).map { unescape(it.groupValues[1]) }.toList()

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")

    /** UTF-8 解出来乱码（替换符多）就按 GBK 再解一次：老课件常是 GBK。 */
    private fun decodeText(bytes: ByteArray): String {
        val utf8 = bytes.toString(Charsets.UTF_8)
        if (utf8.count { it == '�' } <= utf8.length / 200) return utf8
        return runCatching { String(bytes, charset("GBK")) }.getOrDefault(utf8)
    }

    /** 图片文档：[jpeg] 是已缩放压缩好的 JPEG 字节，失败传 null。 */
    fun imageDoc(name: String, jpeg: ByteArray?): Doc =
        if (jpeg == null) Doc(ToolReply.failed("read_image", "decode"))
        else Doc("「$name」是图片，在下一条消息里", listOf(dataUrl(jpeg)))

    fun dataUrl(jpeg: ByteArray) = "data:image/jpeg;base64," + java.util.Base64.getEncoder().encodeToString(jpeg)
}

/** 文档里要各端自己读的两类：PDF 与图片（手机用系统 PdfRenderer / Bitmap，桌面没有 PDF 解析库）。 */
interface AgentDocBackend {

    suspend fun pdf(name: String, bytes: ByteArray, options: AgentDocReader.Options, ocr: DeepSeekOcr?): AgentDocReader.Doc

    fun image(name: String, bytes: ByteArray): AgentDocReader.Doc
}
