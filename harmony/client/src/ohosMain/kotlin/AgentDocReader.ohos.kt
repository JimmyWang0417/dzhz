@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentOcrClient
import com.xjtu.toolbox.agent.KmpAgentDoc
import com.xjtu.toolbox.agent.KmpAgentDocBackend
import com.xjtu.toolbox.agent.KmpAgentDocOptions
import com.xjtu.toolbox.agent.KmpAgentDocReader
import com.xjtu.toolbox.agent.KtorDeepSeekOcr
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.harmony.charset.decode_textbook_gb18030
import com.xjtu.toolbox.platform.SystemZipCodec
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.collapseWhitespace
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.impl.use
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt

internal fun ocrPreferences(accountId: String) = keyValueStore(
    "doc_ocr_" + casSha256(accountId.encodeToByteArray()).toHexString(),
)

/** HarmonyOS 文档读取返回体，与 `KmpAgentDoc` 对齐。 */
internal data class AgentDocResult(val text: String, val images: List<String> = emptyList())

private val readerCounterLock = Any()
private var readerCounter = 0L

private fun nextReaderInstanceKey(): String = synchronizedBlock(readerCounterLock) {
    readerCounter++
    "ohos_doc_$readerCounter"
}

/**
 * HarmonyOS 文档读取器（方案 A：本机离线 `@kit.CoreVisionKit` OCR 优先 + 可切换 DeepSeek 云端 OCR）。
 * - `cfg.offlineOcr == true`：绝不实例化 [KtorDeepSeekOcr]；PDF 扫描页走 `agentPdf` `ocr`（本机识别），
 *   老式 `.doc`/`.ppt` 拒绝上传并返回 `needs_cloud_ocr`。
 * - `cfg.offlineOcr == false`：只要 `cfg.deepSeekToolKey` 非空（独立于 `searchEngine`），
 *   PDF 扫描页和老式 `.doc`/`.ppt` 使用 [KtorDeepSeekOcr] 识别并走 LRU 缓存。
 */
internal class HarmonyAgentDocReader(
    private val config: () -> AgentConfig,
    private val current: () -> Boolean,
) {
    private val instanceKey = nextReaderInstanceKey()
    private val backend = HarmonyAgentDocBackend(instanceKey, current)

    suspend fun read(
        name: String,
        bytes: ByteArray,
        pages: String? = null,
        mode: String = "auto",
        textOffset: Int = 0,
        query: String? = null,
    ): AgentDocResult = withContext(Dispatchers.IO) {
        if (!current()) throw CancellationException("账号已切换")
        val cfg = config()
        val offlineOcr = cfg.offlineOcr
        val ocr: AgentOcrClient? = if (!offlineOcr && cfg.deepSeekToolKey.isNotBlank()) {
            KtorDeepSeekOcr(apiKey = cfg.deepSeekToolKey, current = current)
        } else {
            null
        }
        val doc = KmpAgentDocReader.read(
            backend = backend,
            name = name,
            bytes = bytes,
            options = KmpAgentDocOptions(pages = pages, mode = mode, textOffset = textOffset, query = query),
            ocr = ocr,
            codec = SystemZipCodec,
            offlineOcr = offlineOcr,
            decodeGbk = ::decodeGb18030OrNull,
            cachePrefix = instanceKey,
        )
        if (!current()) throw CancellationException("账号已切换")
        AgentDocResult(doc.text, doc.images)
    }

    private companion object {
        const val MAX_TEXT_DECODE_BYTES = 8 * 1024 * 1024

        fun decodeGb18030OrNull(bytes: ByteArray): String? {
            if (bytes.isEmpty() || bytes.size > MAX_TEXT_DECODE_BYTES) return null
            val output = ByteArray(bytes.size * 3)
            val length = bytes.usePinned { input ->
                output.usePinned { destination ->
                    decode_textbook_gb18030(
                        input.addressOf(0),
                        bytes.size.toULong(),
                        destination.addressOf(0),
                        output.size.toULong(),
                    )
                }
            }
            if (length < 0) return null
            return output.decodeToString(endIndex = length.toInt())
        }
    }
}

private class HarmonyAgentDocBackend(
    private val instanceKey: String,
    private val current: () -> Boolean,
) : KmpAgentDocBackend {
    private val modes = setOf("auto", "info", "search", "text", "images")

    private class Pass(val text: String, val images: List<String> = emptyList())

    override suspend fun pdf(
        name: String,
        bytes: ByteArray,
        options: KmpAgentDocOptions,
        ocr: AgentOcrClient?,
        offlineOcr: Boolean,
    ): KmpAgentDoc {
        require(options.mode in modes) { "mode 应为 auto、info、search、text 或 images" }
        require(options.textOffset >= 0) { "text_offset 不能为负数" }
        if (bytes.isEmpty() || bytes.size > MAX_PDF_BYTES) {
            return KmpAgentDoc(ToolReply.failed("read_pdf", "empty_or_too_large"))
        }
        if (!current()) throw CancellationException("账号已切换")
        val pass = try {
            withStagedExport(bytes) { token ->
                try {
                    val docKey = "$instanceKey:${KmpAgentDocReader.contentKey(bytes)}"
                    when (options.mode) {
                        "info" -> readInfo(name, bytes.size, token)
                        "search" -> readSearch(name, bytes.size, token, options.query?.trim().orEmpty())
                        "images" -> readImages(name, bytes.size, token, options.pages)
                        else -> readTextAndFallback(name, bytes, token, docKey, options, ocr, offlineOcr)
                    }
                } finally {
                    // A post survives cancellation of this coroutine. The Ability also closes on reset.
                    Host.post("agentPdf", token, """{"action":"close"}""")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            throw e
        } catch (e: Exception) {
            return KmpAgentDoc(ToolReply.failed("read_pdf", e.message ?: "pdf_error"))
        }
        if (!current()) throw CancellationException("账号已切换")
        return KmpAgentDoc("${pass.text}\n${ToolReply.EXTERNAL_DATA}", pass.images)
    }

    override fun image(name: String, bytes: ByteArray): KmpAgentDoc =
        KmpAgentDocReader.imageDoc(name, scaleImageToJpeg(bytes))

    private suspend fun callPdf(
        action: String,
        token: String,
        pages: List<Int>? = null,
        query: String? = null,
        maxWidth: Int = PAGE_WIDTH,
    ): JsonObject {
        if (!current()) throw CancellationException("账号已切换")
        val body = buildJsonObject {
            put("action", action)
            if (pages != null) {
                put("pages", buildJsonArray { pages.forEach { add(JsonPrimitive(it)) } })
            }
            if (query != null) put("query", query)
            if (action == "render" || action == "ocr") put("maxWidth", maxWidth)
        }.toString()
        val raw = Host.call("agentPdf", token, body)
        if (!current()) throw CancellationException("账号已切换")
        return AppJson.parseToJsonElement(raw).jsonObject
    }

    private fun header(name: String, byteSize: Int, pageCount: Int): String =
        "file: $name; format: pdf; bytes: $byteSize; pages: $pageCount; page_numbering: physical_1_based"

    private suspend fun readInfo(name: String, byteSize: Int, token: String): Pass {
        val json = callPdf("info", token)
        val pageCount = json["pageCount"]?.jsonPrimitive?.intOrNull ?: error("PDF 页数无效")
        val textAvailable = json["textAvailable"]?.jsonPrimitive?.booleanOrNull == true
        val heads = json["heads"]?.jsonArray.orEmpty()
        val blank = json["blankPages"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }
        val truncated = json["truncated"]?.jsonPrimitive?.booleanOrNull == true
        val summary = buildString {
            append(header(name, byteSize, pageCount)).append('\n')
            if (!textAvailable) {
                append("text_unavailable: 系统版本低于 API 23，无法提取 PDF 内嵌文字；auto 将尝试本机 OCR、云端 OCR 或转图\n")
            } else {
                append("page_heads（每页首行，可据此定位）:\n")
                for (item in heads) {
                    val obj = item.jsonObject
                    val page = obj["page"]?.jsonPrimitive?.intOrNull ?: continue
                    val head = obj["head"]?.jsonPrimitive?.content.orEmpty()
                    append("$page: ${head.take(40)}\n")
                }
                if (truncated) append("heads_truncated: 只列前 $HEAD_PAGES 页，后面用 mode=search 找\n")
                if (blank.isNotEmpty()) append("image_only_pages: ${ranges(blank)}（扫描或纯图，auto 会识别或转图）\n")
            }
            append("outline: 系统接口不提供书签，找章节用 mode=search 加 query")
        }.trimEnd()
        return Pass(summary)
    }

    private suspend fun readSearch(name: String, byteSize: Int, token: String, query: String): Pass {
        if (query.isEmpty()) return Pass(ToolReply.missing("query"))
        val json = callPdf("search", token, query = query)
        val pageCount = json["pageCount"]?.jsonPrimitive?.intOrNull ?: error("PDF 页数无效")
        val head = header(name, byteSize, pageCount)
        if (json["available"]?.jsonPrimitive?.booleanOrNull != true) {
            return Pass("$head\nsearch_unavailable: 系统低于 API 21，不能检索 PDF 文字；用 mode=auto 或 mode=images 读取")
        }
        val hitPages = json["hitPages"]?.jsonPrimitive?.intOrNull ?: 0
        val truncated = json["truncated"]?.jsonPrimitive?.booleanOrNull == true
        val unsearchable = json["unsearchablePages"]?.jsonPrimitive?.intOrNull ?: 0
        val hits = json["hits"]?.jsonArray.orEmpty()
        val summary = buildString {
            append(head).append('\n')
            append("query: $query; hit_pages: $hitPages\n")
            for (item in hits) {
                val obj = item.jsonObject
                val page = obj["page"]?.jsonPrimitive?.intOrNull ?: continue
                val count = obj["count"]?.jsonPrimitive?.intOrNull ?: 1
                val snippet = obj["snippet"]?.jsonPrimitive?.content.orEmpty().collapseWhitespace()
                append("$page（$count 处）: $snippet\n")
            }
            if (truncated) append("hits_truncated: 只列前 $SEARCH_HITS 页\n")
            if (unsearchable > 0) append("unsearchable_pages: $unsearchable（无文字层的扫描页检索不到）\n")
        }.trimEnd()
        return Pass(summary)
    }

    private suspend fun readImages(name: String, byteSize: Int, token: String, rawPages: String?): Pass {
        val countJson = callPdf("count", token)
        val pageCount = countJson["pageCount"]?.jsonPrimitive?.intOrNull ?: error("PDF 页数无效")
        val selected = KmpAgentDocReader.selectPages(rawPages, pageCount, IMAGE_PAGES)
        val rendered = renderPages(token, selected)
        val imgs = selected.mapNotNull { rendered[it] }.map { "data:image/jpeg;base64,$it" }
        val note = if (selected.isEmpty()) "" else "\n页面图（第 ${selected.joinToString(",")} 页）在下一条消息中。"
        return Pass("${header(name, byteSize, pageCount)}\nimage_pages: ${selected.joinToString(",")}$note", imgs)
    }

    private suspend fun readTextAndFallback(
        name: String,
        bytes: ByteArray,
        token: String,
        docKey: String,
        options: KmpAgentDocOptions,
        ocr: AgentOcrClient?,
        offlineOcr: Boolean,
    ): Pass {
        val countJson = callPdf("count", token)
        val pageCount = countJson["pageCount"]?.jsonPrimitive?.intOrNull ?: error("PDF 页数无效")
        val selected = KmpAgentDocReader.selectPages(options.pages, pageCount, TEXT_PAGES)
        require(options.textOffset == 0 || selected.size == 1) { "text_offset 只用于单页续读" }
        val textJson = callPdf("text", token, pages = selected)
        val pageTexts = textJson["pages"]?.jsonObject ?: JsonObject(emptyMap())
        val empty = mutableListOf<Int>()
        val body = StringBuilder()
        var readCount = 0
        for (page in selected) {
            val text = pageTexts[page.toString()]?.jsonPrimitive?.content.orEmpty().trim()
            readCount++
            body.append("\n【PDF 第 $page 页】\n")
            if (text.isBlank()) {
                empty += page
                body.append("text: empty\n")
            } else {
                val from = options.textOffset.coerceAtMost(text.length)
                val end = minOf(text.length, from + (TEXT_LIMIT - body.length).coerceAtLeast(0))
                body.append(text, from, end).append('\n')
                if (end < text.length) {
                    body.append("text_truncated: page=$page; next: pages=$page, text_offset=$end\n")
                    break
                }
            }
            if (body.length >= TEXT_LIMIT) break
        }
        selected.drop(readCount).takeIf { it.isNotEmpty() }?.let {
            body.append("unread_pages: ${it.joinToString(",")}\n")
        }
        val baseText = "${header(name, bytes.size, pageCount)}\n$body"
        return when {
            empty.isEmpty() -> Pass(baseText)
            options.mode == "text" -> Pass("$baseText\nimage_pages: ${empty.joinToString(",")}; 可用 mode=images 读取")
            offlineOcr -> runLocalOcr(baseText, token, empty.take(OCR_PAGES))
            ocr != null -> runCloudOcr(baseText, name, token, docKey, empty.take(OCR_PAGES), ocr)
            else -> {
                val toRender = empty.take(IMAGE_PAGES)
                val more = empty.drop(IMAGE_PAGES)
                val rendered = renderPages(token, toRender)
                val imgs = toRender.mapNotNull { rendered[it] }.map { "data:image/jpeg;base64,$it" }
                val pending = if (more.isEmpty()) "" else "\nimage_pages_pending: ${more.joinToString(",")}"
                val note = if (imgs.isEmpty()) "" else "\n页面图（第 ${toRender.joinToString(",")} 页）在下一条消息中。"
                Pass("$baseText$pending$note", imgs)
            }
        }
    }

    private suspend fun runLocalOcr(baseText: String, token: String, pages: List<Int>): Pass {
        val json = callPdf("ocr", token, pages = pages)
        val results = json["results"]?.jsonArray ?: JsonArray(emptyList())
        val text = StringBuilder(baseText)
        val fallbackPages = mutableListOf<Int>()
        val fallbackImages = mutableListOf<String>()
        for (item in results) {
            val obj = item.jsonObject
            val page = obj["page"]?.jsonPrimitive?.intOrNull ?: continue
            val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
            val recognized = obj["text"]?.jsonPrimitive?.content.orEmpty().trim()
            val reason = obj["reason"]?.jsonPrimitive?.content.orEmpty()
            val imageBase64 = obj["imageBase64"]?.jsonPrimitive?.content.orEmpty()
            if (ok && recognized.isNotBlank()) {
                text.append("\n【PDF 第 $page 页·本机 OCR】\n").append(recognized.take(TEXT_LIMIT / OCR_PAGES * 2))
            } else {
                text.append("\n【PDF 第 $page 页·本机 OCR】")
                    .append(if (!ok) "failed: ${reason.ifBlank { "ocr_failed" }}" else "无文字，可能是纯图")
                if (imageBase64.isNotBlank() && fallbackImages.size < IMAGE_PAGES) {
                    fallbackPages += page
                    fallbackImages += "data:image/jpeg;base64,$imageBase64"
                }
            }
        }
        text.append("\nocr_note: 扫描页已由本机离线 OCR 识别为文字；公式、图表要看原样用 mode=images")
        if (fallbackImages.isNotEmpty()) {
            text.append("\n页面图（第 ${fallbackPages.joinToString(",")} 页）在下一条消息中。")
        }
        return Pass(text.toString(), fallbackImages)
    }

    private suspend fun runCloudOcr(
        baseText: String,
        name: String,
        token: String,
        docKey: String,
        pages: List<Int>,
        ocr: AgentOcrClient,
    ): Pass {
        val rendered = renderPages(token, pages)
        val results = coroutineScope {
            pages.mapNotNull { page ->
                val b64 = rendered[page] ?: return@mapNotNull null
                val jpeg = runCatching { Base64.decode(b64) }.getOrNull() ?: return@mapNotNull null
                async {
                    Triple(
                        page,
                        b64,
                        KmpAgentDocReader.cachedOcr(ocr, "$docKey:$page", "$name-p$page.jpg", jpeg),
                    )
                }
            }.awaitAll()
        }
        val text = StringBuilder(baseText)
        val fallbackPages = mutableListOf<Int>()
        val fallbackImages = mutableListOf<String>()
        for ((page, b64, r) in results) {
            val recognized = (r as? AgentOcrClient.Result.Ok)?.pages?.firstOrNull().orEmpty()
            if (recognized.isNotBlank()) {
                text.append("\n【PDF 第 $page 页·OCR】\n").append(recognized.take(TEXT_LIMIT / OCR_PAGES * 2))
            } else {
                text.append("\n【PDF 第 $page 页·OCR】")
                    .append(if (r is AgentOcrClient.Result.Failed) "failed: ${r.reason}" else "无文字，可能是纯图")
                if (fallbackImages.size < IMAGE_PAGES) {
                    fallbackPages += page
                    fallbackImages += "data:image/jpeg;base64,$b64"
                }
            }
        }
        text.append("\nocr_note: 扫描页已识别为文字；公式、图表要看原样用 mode=images")
        if (fallbackImages.isNotEmpty()) {
            text.append("\n页面图（第 ${fallbackPages.joinToString(",")} 页）在下一条消息中。")
        }
        return Pass(text.toString(), fallbackImages)
    }

    private suspend fun renderPages(token: String, pages: List<Int>): Map<Int, String> {
        if (pages.isEmpty()) return emptyMap()
        val json = callPdf("render", token, pages = pages)
        val obj = json["pages"]?.jsonObject ?: return emptyMap()
        return buildMap {
            for (page in pages) {
                val b64 = obj[page.toString()]?.jsonPrimitive?.content.orEmpty()
                if (b64.isNotBlank()) put(page, b64)
            }
        }
    }

    private fun ranges(pages: List<Int>): String = buildList {
        var start = pages.first()
        var prev = start
        for (p in pages.drop(1) + Int.MIN_VALUE) {
            if (p == prev + 1) {
                prev = p
                continue
            }
            add(if (start == prev) "$start" else "$start-$prev")
            start = p
            prev = p
        }
    }.joinToString(",")

    private fun scaleImageToJpeg(bytes: ByteArray): ByteArray? = runCatching {
        Image.makeFromEncoded(bytes).use { source ->
            val longest = maxOf(source.width, source.height)
            if (longest <= 0) return@use null
            val scale = minOf(1.0, IMAGE_MAX_EDGE.toDouble() / longest.toDouble())
            if (scale >= 1.0) {
                source.encodeToData(EncodedImageFormat.JPEG, IMAGE_JPEG_QUALITY)?.use { it.bytes }
            } else {
                val outW = (source.width * scale).roundToInt().coerceAtLeast(1)
                val outH = (source.height * scale).roundToInt().coerceAtLeast(1)
                Surface.makeRasterN32Premul(outW, outH).use { surface ->
                    surface.canvas.drawImageRect(
                        source,
                        Rect.makeWH(source.width.toFloat(), source.height.toFloat()),
                        Rect.makeWH(outW.toFloat(), outH.toFloat()),
                        SamplingMode.LINEAR,
                        null,
                        true,
                    )
                    surface.makeImageSnapshot().use { scaled ->
                        scaled.encodeToData(EncodedImageFormat.JPEG, IMAGE_JPEG_QUALITY)?.use { it.bytes }
                    }
                }
            }
        }
    }.getOrNull()

    private companion object {
        const val MAX_PDF_BYTES = 32 * 1024 * 1024
        const val TEXT_LIMIT = 12_000
        const val TEXT_PAGES = 20
        const val IMAGE_PAGES = 4
        const val OCR_PAGES = 8
        const val HEAD_PAGES = 150
        const val SEARCH_HITS = 30
        const val PAGE_WIDTH = 1400
        const val IMAGE_MAX_EDGE = 1600
        const val IMAGE_JPEG_QUALITY = 82
    }
}
