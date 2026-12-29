package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentDocumentPages
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.campus.decodeCampusText
import com.xjtu.toolbox.platform.BoundedZip
import com.xjtu.toolbox.util.collapseWhitespace
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.sizeOf
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGSizeMake
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFPage
import platform.PDFKit.kPDFDisplayBoxCropBox
import platform.zlib.MAX_WBITS
import platform.zlib.ZLIB_VERSION
import platform.zlib.Z_BUF_ERROR
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.crc32 as zlibCrc32
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2_
import platform.zlib.z_stream
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 读一份文档的结果：[text] 进工具结果；[images] 是要给模型看的页面图（data uri）。 */
internal class IosAgentDoc(val text: String, val images: List<String> = emptyList())

/** 工具参数：页码或段号、模式、单页续读偏移、检索词。 */
internal class IosDocOptions(val pages: String?, val mode: String, val textOffset: Int, val query: String?)

/**
 * 小岱读学辅资料和思源附件，全在本机做。PDF 用系统的 PDFKit 取文字，扫描页转成图给模型看；
 * docx / pptx / xlsx 解压取正文。老式 doc / ppt 本机读不了，如实说明。
 */
internal object IosAgentDocs {
    private const val TEXT_CHARS = 6_000
    private const val PDF_TEXT_CHARS = 12_000
    private const val PDF_TEXT_PAGES = 20
    private const val PDF_IMAGE_PAGES = 4
    private const val PDF_HEADS = 150
    private const val PDF_HITS = 30
    private const val PAGE_EDGE = 1_600.0
    private const val ZIP_ENTRY_BYTES = 32L * 1024 * 1024

    private val PLAIN = setOf(
        "txt", "md", "markdown", "csv", "json", "html", "htm", "xml", "tex", "py", "java", "c", "cpp", "h", "kt", "js", "m", "log",
    )
    private val IMAGES = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp", "heic")

    private fun ext(name: String) = name.substringAfterLast('.', "").lowercase()

    fun read(name: String, bytes: ByteArray, options: IosDocOptions): IosAgentDoc = try {
        when (ext(name)) {
            "pdf" -> pdf(name, bytes, options)
            "docx" -> chunk(name, docx(bytes), options.pages)
            "pptx" -> slides(name, pptx(bytes), options.pages)
            "xlsx" -> chunk(name, xlsx(bytes), options.pages)
            in IMAGES -> image(name, bytes)
            in PLAIN -> chunk(name, decodeCampusText(bytes), options.pages)
            else -> IosAgentDoc("result: unsupported_type; file: $name; 暂不支持该格式；supported: pdf, docx, pptx, xlsx, 图片, 纯文本") // l10n-ignore
        }
    } catch (e: Exception) {
        // 页码、模式写错时的说明就在消息里，原样交给模型改
        IosAgentDoc(ToolReply.failed("read_file", e.message ?: "文件无法解析")) // l10n-ignore
    }

    private fun image(name: String, bytes: ByteArray): IosAgentDoc {
        val jpeg = iosJpeg(bytes, PAGE_EDGE) ?: return IosAgentDoc(ToolReply.failed("read_image", "decode"))
        return IosAgentDoc("「$name」是图片，在下一条消息里", listOf(jpegDataUri(jpeg))) // l10n-ignore
    }

    private fun chunk(name: String, text: String, pages: String?): IosAgentDoc {
        if (text.isBlank()) return IosAgentDoc(ToolReply.empty("text: $name"))
        val total = (text.length + TEXT_CHARS - 1) / TEXT_CHARS
        val part = (Regex("""\d+""").find(pages.orEmpty())?.value?.toIntOrNull() ?: 1).coerceIn(1, total)
        val body = text.substring((part - 1) * TEXT_CHARS, minOf(text.length, part * TEXT_CHARS))
        val title = if (total > 1) "（第 $part/$total 段）" else "" // l10n-ignore
        val more = if (part < total) "\n…（共 $total 段，这是第 $part 段；要看下一段带 pages=${part + 1}）" else "" // l10n-ignore
        return IosAgentDoc("「$name」内容$title：\n$body$more\n${ToolReply.EXTERNAL_DATA}") // l10n-ignore
    }

    private fun slides(name: String, slides: List<String>, pages: String?): IosAgentDoc {
        if (slides.none { it.isNotBlank() }) return IosAgentDoc(ToolReply.empty("slides: $name"))
        val selected = AgentDocumentPages.select(pages, slides.size, 20)
        val body = selected.joinToString("\n") { "【第 $it 页】${slides[it - 1]}" } // l10n-ignore
        return IosAgentDoc(
            "「$name」幻灯片文字：\n$body\n共 ${slides.size} 页；本次页码：${selected.joinToString(",")}\n${ToolReply.EXTERNAL_DATA}", // l10n-ignore
        )
    }

    // ── PDF ──

    private fun pdf(name: String, bytes: ByteArray, options: IosDocOptions): IosAgentDoc {
        require(options.textOffset >= 0) { "text_offset 不能为负数" } // l10n-ignore
        // 打不开的文件，构造会直接抛空指针
        val document = runCatching { PDFDocument(data = bytes.toNSData()) }.getOrNull()
        val count = document?.pageCount?.toInt() ?: 0
        if (document == null || count == 0) return IosAgentDoc(ToolReply.failed("read_pdf", "文件损坏、已加密或没有页面")) // l10n-ignore
        val header = "file: $name; format: pdf; bytes: ${bytes.size}; pages: $count; page_numbering: physical_1_based"
        return when (options.mode) {
            "info" -> IosAgentDoc("$header\n${heads(document, count)}\n${ToolReply.EXTERNAL_DATA}")
            "search" -> IosAgentDoc("$header\n${search(document, count, options.query?.trim().orEmpty())}\n${ToolReply.EXTERNAL_DATA}")
            "images" -> withImages(header, document, AgentDocumentPages.select(options.pages, count, PDF_IMAGE_PAGES))
            "auto", "text" -> {
                val (body, empty) = pdfText(document, count, options)
                when {
                    empty.isEmpty() -> IosAgentDoc("$header\n$body\n${ToolReply.EXTERNAL_DATA}")
                    options.mode == "text" -> IosAgentDoc(
                        "$header\n$body\nimage_pages: ${empty.joinToString(",")}; 可用 mode=images 读取\n${ToolReply.EXTERNAL_DATA}", // l10n-ignore
                    )
                    else -> {
                        val rest = empty.drop(PDF_IMAGE_PAGES)
                        val pending = if (rest.isEmpty()) "" else "\nimage_pages_pending: ${rest.joinToString(",")}"
                        withImages("$header\n$body$pending", document, empty.take(PDF_IMAGE_PAGES))
                    }
                }
            }
            else -> error("mode 应为 auto、info、search、text 或 images") // l10n-ignore
        }
    }

    private fun page(document: PDFDocument, number: Int): PDFPage? = document.pageAtIndex((number - 1).toULong())

    private fun pageText(document: PDFDocument, number: Int): String = page(document, number)?.string?.trim().orEmpty()

    private fun withImages(text: String, document: PDFDocument, pages: List<Int>): IosAgentDoc {
        val rendered = pages.mapNotNull { number -> page(document, number)?.let(::render)?.let { number to it } }
        val note = if (rendered.isEmpty()) "\n页面图生成失败" else // l10n-ignore
            "\n页面图（第 ${rendered.joinToString(",") { it.first.toString() }} 页）在下一条消息中。" // l10n-ignore
        return IosAgentDoc("$text$note\n${ToolReply.EXTERNAL_DATA}", rendered.map { jpegDataUri(it.second) })
    }

    private fun render(page: PDFPage): ByteArray? {
        val (width, height) = page.boundsForBox(kPDFDisplayBoxCropBox).useContents { size.width to size.height }
        if (width <= 0.0 || height <= 0.0) return null
        // 旋转过的页宽高是反的，给一个正方形的框，系统按实际比例缩进去
        return iosJpeg(page.thumbnailOfSize(CGSizeMake(PAGE_EDGE, PAGE_EDGE), kPDFDisplayBoxCropBox), PAGE_EDGE)
    }

    /** 正文，以及其中没有文字的页（扫描件）。 */
    private fun pdfText(document: PDFDocument, count: Int, options: IosDocOptions): Pair<String, List<Int>> {
        val selected = AgentDocumentPages.select(options.pages, count, PDF_TEXT_PAGES)
        require(options.textOffset == 0 || selected.size == 1) { "text_offset 只用于单页续读" } // l10n-ignore
        val empty = mutableListOf<Int>()
        val body = StringBuilder()
        var read = 0
        for (number in selected) {
            val text = pageText(document, number)
            read++
            body.append("\n【PDF 第 $number 页】\n") // l10n-ignore
            if (text.isEmpty()) {
                empty += number
                body.append("text: empty\n")
            } else {
                val from = options.textOffset.coerceAtMost(text.length)
                val end = minOf(text.length, from + (PDF_TEXT_CHARS - body.length).coerceAtLeast(0))
                body.append(text.substring(from, end)).append('\n')
                if (end < text.length) {
                    body.append("text_truncated: page=$number; next: pages=$number, text_offset=$end\n")
                    break
                }
            }
            if (body.length >= PDF_TEXT_CHARS) break
        }
        selected.drop(read).takeIf { it.isNotEmpty() }?.let { body.append("unread_pages: ${it.joinToString(",")}\n") }
        return body.toString() to empty
    }

    /** 每页首行当目录用：幻灯片的首行多半就是标题。 */
    private fun heads(document: PDFDocument, count: Int): String = buildString {
        val total = minOf(count, PDF_HEADS)
        val blank = mutableListOf<Int>()
        append("page_heads（每页首行，可据此定位）:\n") // l10n-ignore
        for (number in 1..total) {
            val head = pageText(document, number).lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
            if (head == null) blank += number else append("$number: ${head.take(40)}\n")
        }
        if (count > total) append("heads_truncated: 只列前 $total 页，后面用 mode=search 找\n") // l10n-ignore
        if (blank.isNotEmpty()) append("image_only_pages: ${blank.joinToString(",")}（扫描或纯图）\n") // l10n-ignore
    }.trimEnd()

    private fun search(document: PDFDocument, count: Int, query: String): String {
        if (query.isEmpty()) return ToolReply.missing("query")
        val hits = mutableListOf<String>()
        var hitPages = 0
        var blank = 0
        for (number in 1..count) {
            val text = pageText(document, number)
            if (text.isEmpty()) blank++
            val at = text.indexOf(query, ignoreCase = true)
            if (at < 0) continue
            hitPages++
            if (hits.size < PDF_HITS) {
                val snippet = text.substring((at - 40).coerceAtLeast(0), (at + query.length + 60).coerceAtMost(text.length))
                hits += "$number: ${snippet.collapseWhitespace()}"
            }
        }
        val scanned = if (blank > 0) "\nimage_only_pages: $blank 页没有文字，检索不到" else "" // l10n-ignore
        if (hits.isEmpty()) return ToolReply.empty("query: $query") + scanned
        return "hit_pages: $hitPages\n${hits.joinToString("\n")}$scanned"
    }

    // ── Office ──

    private fun docx(bytes: ByteArray): String =
        zipText(bytes) { it == "word/document.xml" }.firstOrNull()?.second
            ?.split("</w:p>")
            ?.map { xmlTexts(it, "w:t").joinToString("") }
            ?.filter { it.isNotBlank() }
            ?.joinToString("\n")
            .orEmpty()

    private fun pptx(bytes: ByteArray): List<String> =
        zipText(bytes) { it.startsWith("ppt/slides/slide") && it.endsWith(".xml") }
            .sortedBy { (name, _) -> numberIn(name) }
            .map { (_, xml) -> xmlTexts(xml, "a:t").joinToString(" ") }

    /** 同一行的单元格用制表符隔开；文本单元格里存的是共享字符串表的序号，要换成表里的字。 */
    private fun xlsx(bytes: ByteArray): String {
        val shared = "xl/sharedStrings.xml"
        val parts = zipText(bytes) { it == shared || (it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml")) }
        val strings = parts.firstOrNull { it.first == shared }?.second.orEmpty()
            .let { xml -> SHARED.findAll(xml).map { xmlTexts(it.groupValues[1], "t").joinToString("") }.toList() }
        return parts.filter { it.first != shared }
            .sortedBy { (name, _) -> numberIn(name) }
            .joinToString("\n") { (_, xml) -> sheetRows(xml, strings) }
    }

    private fun sheetRows(xml: String, strings: List<String>): String = ROW.findAll(xml).map { row ->
        val cells = mutableListOf<String>()
        CELL.findAll(row.groupValues[1]).forEach { cell ->
            // 空单元格在文件里常常不写，按列号补上，后面的列才不会往前挪
            val column = REFERENCE.find(cell.groupValues[1])?.groupValues?.get(1)?.fold(0) { n, c -> n * 26 + (c - 'A' + 1) }
            while (column != null && cells.size < column - 1) cells += ""
            val body = cell.groupValues[2]
            val value = VALUE.find(body)?.groupValues?.get(1)?.let(::unescape)
            cells += if ("t=\"s\"" in cell.groupValues[1]) value?.toIntOrNull()?.let(strings::getOrNull).orEmpty()
            else value ?: xmlTexts(body, "t").joinToString("")
        }
        cells.joinToString("\t").trimEnd()
    }.filter { it.isNotBlank() }.joinToString("\n")

    private val SHARED = Regex("""<si(?:\s[^>]*)?>([\s\S]*?)</si>""")
    private val ROW = Regex("""<row(?:\s[^>]*)?>([\s\S]*?)</row>""")
    private val CELL = Regex("""<c(\s[^>]*?)?(?:/>|>([\s\S]*?)</c>)""")
    private val REFERENCE = Regex("""\br="([A-Z]{1,3})\d+"""")
    private val VALUE = Regex("""<v>([^<]*)</v>""")

    private fun numberIn(name: String): Int = Regex("""(\d+)\.xml$""").find(name)?.groupValues?.get(1)?.toIntOrNull() ?: 0

    private fun xmlTexts(xml: String, tag: String): List<String> =
        Regex("""<$tag(?:\s[^>]*)?>([^<]*)</$tag>""").findAll(xml).map { unescape(it.groupValues[1]) }.toList()

    private fun unescape(text: String) = text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")

    private fun zipText(bytes: ByteArray, want: (String) -> Boolean): List<Pair<String, String>> {
        val zip = BoundedZip(bytes, maxEntries = 10_000, maxEntryBytes = Int.MAX_VALUE.toLong(), codec = ZlibCodec)
        return zip.names.filter(want).map { name ->
            require(zip.size(name) <= ZIP_ENTRY_BYTES) { IosStrings.current.commonFileTooLarge }
            val content = ByteArray(zip.size(name))
            var offset = 0
            zip.read(name) { chunk, count ->
                chunk.copyInto(content, offset, 0, count)
                offset += count
            }
            name to content.decodeToString()
        }
    }
}

/** 压缩包里用的是不带头的 deflate，负的窗口位数就是告诉 zlib 这一点。 */
private object ZlibCodec : BoundedZip.Codec {
    private const val CHUNK = 64 * 1024

    override fun inflateRaw(input: ByteArray, offset: Int, length: Int, emit: (ByteArray, Int) -> Unit) {
        if (length == 0) return
        val output = ByteArray(CHUNK)
        memScoped {
            val stream = alloc<z_stream>()
            stream.zalloc = null
            stream.zfree = null
            stream.opaque = null
            stream.next_in = null
            stream.avail_in = 0u
            check(inflateInit2_(stream.ptr, -MAX_WBITS, ZLIB_VERSION, sizeOf<z_stream>().toInt()) == Z_OK) { IosStrings.current.agentInflateInitFailed }
            try {
                input.usePinned { source ->
                    output.usePinned { target ->
                        stream.next_in = source.addressOf(offset).reinterpret()
                        stream.avail_in = length.convert()
                        while (true) {
                            stream.next_out = target.addressOf(0).reinterpret()
                            stream.avail_out = CHUNK.convert()
                            val status = inflate(stream.ptr, Z_NO_FLUSH)
                            val produced = CHUNK - stream.avail_out.toInt()
                            if (produced > 0) emit(output, produced)
                            if (status == Z_STREAM_END) break
                            check(status == Z_OK || (status == Z_BUF_ERROR && produced > 0)) { IosStrings.current.agentZipCorrupted }
                        }
                    }
                }
            } finally {
                inflateEnd(stream.ptr)
            }
        }
    }

    override fun crc32(previous: UInt, chunk: ByteArray, count: Int): UInt = chunk.usePinned {
        zlibCrc32(previous.toULong(), it.addressOf(0).reinterpret(), count.toUInt()).toUInt()
    }
}
