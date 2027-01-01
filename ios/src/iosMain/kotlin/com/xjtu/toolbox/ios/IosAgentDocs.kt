package com.xjtu.toolbox.ios

import com.xjtu.toolbox.agent.AgentDocBackend
import com.xjtu.toolbox.agent.AgentDocReader
import com.xjtu.toolbox.agent.AgentDocumentPages
import com.xjtu.toolbox.agent.AgentOcrClient
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.util.collapseWhitespace
import kotlinx.cinterop.useContents
import platform.CoreGraphics.CGSizeMake
import platform.PDFKit.PDFDocument
import platform.PDFKit.PDFPage
import platform.PDFKit.kPDFDisplayBoxCropBox

/**
 * iPhone 上的文档读法，全在本机做：PDF 用系统的 PDFKit 取文字，扫描页转成图给模型看；图片缩放后给模型看。
 * 没有接 OCR，老式 doc、ppt 读不了。
 */
internal object IosAgentDocs : AgentDocBackend {
    private const val PDF_TEXT_CHARS = 12_000
    private const val PDF_TEXT_PAGES = 20
    private const val PDF_IMAGE_PAGES = 4
    private const val PDF_HEADS = 150
    private const val PDF_HITS = 30
    private const val PAGE_EDGE = 1_600.0

    override val zip = iosZipCodec

    override val legacyOfficeNote get() = "iPhone 上读不了老式 doc、ppt，请先另存为 docx、pptx 或 PDF 再读" // l10n-ignore

    override fun image(name: String, bytes: ByteArray) = AgentDocReader.imageDoc(name, iosJpeg(bytes, PAGE_EDGE))

    override suspend fun pdf(name: String, bytes: ByteArray, options: AgentDocReader.Options, ocr: AgentOcrClient?): AgentDocReader.Doc {
        require(options.textOffset >= 0) { "text_offset 不能为负数" } // l10n-ignore
        // 打不开的文件，构造会直接抛空指针
        val document = runCatching { PDFDocument(data = bytes.toNSData()) }.getOrNull()
        val count = document?.pageCount?.toInt() ?: 0
        if (document == null || count == 0) return AgentDocReader.Doc(ToolReply.failed("read_pdf", "文件损坏、已加密或没有页面")) // l10n-ignore
        val header = "file: $name; format: pdf; bytes: ${bytes.size}; pages: $count; page_numbering: physical_1_based"
        return when (options.mode) {
            "info" -> AgentDocReader.Doc("$header\n${heads(document, count)}\n${ToolReply.EXTERNAL_DATA}")
            "search" -> AgentDocReader.Doc("$header\n${search(document, count, options.query?.trim().orEmpty())}\n${ToolReply.EXTERNAL_DATA}")
            "images" -> withImages(header, document, AgentDocumentPages.select(options.pages, count, PDF_IMAGE_PAGES))
            "auto", "text" -> {
                val (body, empty) = pdfText(document, count, options)
                when {
                    empty.isEmpty() -> AgentDocReader.Doc("$header\n$body\n${ToolReply.EXTERNAL_DATA}")
                    options.mode == "text" -> AgentDocReader.Doc(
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

    private fun withImages(text: String, document: PDFDocument, pages: List<Int>): AgentDocReader.Doc {
        val rendered = pages.mapNotNull { number -> page(document, number)?.let(::render)?.let { number to it } }
        val note = if (rendered.isEmpty()) "\n页面图生成失败" else // l10n-ignore
            "\n页面图（第 ${rendered.joinToString(",") { it.first.toString() }} 页）在下一条消息中。" // l10n-ignore
        return AgentDocReader.Doc("$text$note\n${ToolReply.EXTERNAL_DATA}", rendered.map { AgentDocReader.dataUrl(it.second) })
    }

    private fun render(page: PDFPage): ByteArray? {
        val (width, height) = page.boundsForBox(kPDFDisplayBoxCropBox).useContents { size.width to size.height }
        if (width <= 0.0 || height <= 0.0) return null
        // 旋转过的页宽高是反的，给一个正方形的框，系统按实际比例缩进去
        return iosJpeg(page.thumbnailOfSize(CGSizeMake(PAGE_EDGE, PAGE_EDGE), kPDFDisplayBoxCropBox), PAGE_EDGE)
    }

    /** 正文，以及其中没有文字的页（扫描件）。 */
    private fun pdfText(document: PDFDocument, count: Int, options: AgentDocReader.Options): Pair<String, List<Int>> {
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
}
