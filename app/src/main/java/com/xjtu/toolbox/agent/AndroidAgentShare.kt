package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.platform.keyValueStore
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal fun androidAgentShareStore(): AgentShareStore {
    AccountContext.restoreIfNeeded()
    return AgentShareStore(keyValueStore("agent_shares" + AccountContext.safeSuffix()),
        deleteImages = { paths -> paths.forEach { File(it).delete() } })
}

internal fun receiveAgentShare(text: String, images: List<String> = emptyList()) {
    if (androidAgentShareStore().add(text, images) != null) AgentShareInbox.received()
}

internal data class ImportedAgentShare(
    val text: String,
    val images: List<String>,
    val unsupported: Boolean,
    /** 有文档超过大小上限，没导入。 */
    val tooLarge: Boolean = false,
    /** 图片超过一次能附的张数，后面的没导入。 */
    val imagesOmitted: Boolean = false,
    /** 有文件读不了时的具体原因。 */
    val problem: String? = null,
) {
    /** 要告诉用户的具体原因；没有或只是类型不支持时为 null，由各入口自己说。 */
    val notice: String? get() = when {
        problem != null -> problem
        tooLarge -> AppStrings.current.shareDocumentTooLarge(MAX_DOCUMENT_BYTES / (1024 * 1024))
        imagesOmitted && !unsupported -> AppStrings.current.mainShareImageLimitDynamic(AgentVision.MAX_IMAGES_PER_MESSAGE)
        else -> null
    }
}

/**
 * 把分享或拖入的附件读成文字与图片。类型先看提供方、再看文件名；
 * 两者都说不清（空或 octet-stream，QQ 等常见）时先按图片解码，不行再按文本读。
 */
internal suspend fun importAgentShare(context: Context, text: String, uris: List<String>, mime: String?): ImportedAgentShare = withContext(Dispatchers.IO) {
    val texts = mutableListOf<SharedText>()
    val images = mutableListOf<String>()
    var unsupported = false
    var tooLarge = false
    var imagesOmitted = false
    var problem: String? = null
    try {
        for (raw in uris) {
            ensureActive()
            val uri = Uri.parse(raw)
            try {
                val type = (context.contentResolver.getType(uri) ?: mime).orEmpty().lowercase()
                val name = displayName(context, uri)
                val extension = name.substringAfterLast('.', "").lowercase()
                val document = DOCUMENT_TYPES[type] ?: extension.takeIf { it in DOCUMENT_TYPES.values }
                if (document != null) {
                    when (val read = readSharedDocument(context, uri, name, document, AgentVision.MAX_IMAGES_PER_MESSAGE - images.size)) {
                        is SharedDocument.Read -> { texts += read.text; images += read.images }
                        SharedDocument.TooLarge -> tooLarge = true
                        SharedDocument.NoImageRoom -> imagesOmitted = true
                        SharedDocument.Unreadable -> unsupported = true
                    }
                    continue
                }
                val isImage = type.startsWith("image/") || extension in IMAGE_EXTENSIONS
                val isText = type.startsWith("text/") || type == "message/rfc822" || extension in TEXT_EXTENSIONS
                val unknown = !isImage && !isText && (type.isEmpty() || type == "application/octet-stream" || type == "*/*")
                val imageRoom = images.size < AgentVision.MAX_IMAGES_PER_MESSAGE
                if (isImage && !imageRoom) {
                    imagesOmitted = true
                    continue
                }
                val image = if (imageRoom && (isImage || unknown)) attachAgentImage(context, uri) else null
                val content = if (image == null && (isText || unknown)) readSharedText(context, uri, html = type == "text/html" || extension in HTML_EXTENSIONS) else null
                when {
                    image != null -> images += image
                    content != null -> texts += SharedText(null, content)
                    unknown && !imageRoom -> imagesOmitted = true
                    else -> unsupported = true
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: BrokenDocument) { problem = AppStrings.current.shareDocumentBroken }
            catch (_: OversizedDocument) { problem = AppStrings.current.shareDocumentOversized }
            catch (_: Exception) { unsupported = true }
        }
        ImportedAgentShare(joinSharedTexts(text, texts, MAX_CHARS), images, unsupported, tooLarge, imagesOmitted, problem)
    } catch (cancelled: CancellationException) {
        images.forEach { File(it).delete() }
        throw cancelled
    }
}

/** 分享进来的一段文字；[title] 是文档的文件名那一行，直接分享的文字没有。 */
internal data class SharedText(val title: String?, val body: String)

/** 拼成一份，总长不超过 [maxChars]。放不下时先照顾短的，剩余字数由长的平分；截断的都写明导入了多少字。 */
internal fun joinSharedTexts(prompt: String, texts: List<SharedText>, maxChars: Int): String {
    val shown = texts.filter { it.body.isNotBlank() }
    var left = (maxChars - prompt.length - shown.sumOf { it.title.orEmpty().length + SEPARATOR_CHARS }).coerceAtLeast(0)
    val rooms = IntArray(shown.size)
    val needsNotice = shown.sumOf { it.body.length } > left
    if (needsNotice) left = (left - shown.size * NOTICE_CHARS).coerceAtLeast(0)
    shown.indices.sortedBy { shown[it].body.length }.forEachIndexed { done, index ->
        rooms[index] = minOf(shown[index].body.length, left / (shown.size - done))
        left -= rooms[index]
    }
    val parts = shown.mapIndexed { index, part ->
        val clipped = rooms[index] < part.body.length
        val head = part.title.orEmpty() + if (clipped) AppStrings.current.shareTextClipped(rooms[index]) else ""
        if (head.isEmpty()) part.body else "$head\n${part.body.take(rooms[index])}"
    }
    return (listOf(prompt) + parts).filter { it.isNotBlank() }.joinToString("\n\n").take(maxChars)
}

private sealed interface SharedDocument {
    class Read(val text: SharedText, val images: List<String> = emptyList()) : SharedDocument
    data object TooLarge : SharedDocument
    data object Unreadable : SharedDocument

    /** 只能附页面图，但图片已经满了。 */
    data object NoImageRoom : SharedDocument
}

/** PDF 和 Office 文档：开头一行是文件名。 */
private fun readSharedDocument(context: Context, uri: Uri, name: String, kind: String, imageRoom: Int): SharedDocument {
    val strings = AppStrings.current
    val bytes = readLimited(context, uri) ?: return SharedDocument.TooLarge
    if (bytes.isEmpty()) return SharedDocument.Unreadable
    val title = "「${name.ifBlank { "${strings.shareDocumentUntitled}.$kind" }}」"
    if (kind != "pdf") {
        val text = AgentDocReader.officeText("x.$kind", bytes, com.xjtu.toolbox.platform.JvmZipCodec) ?: return SharedDocument.Unreadable
        return SharedDocument.Read(SharedText(title, text))
    }
    val pdf = AgentPdfReader.shared(context, bytes, MAX_CHARS, imageRoom.coerceAtLeast(0))
    if (pdf.text.isNotEmpty()) return SharedDocument.Read(SharedText(title, pdf.text))
    if (imageRoom <= 0) return SharedDocument.NoImageRoom
    val account = AccountContext.activeAccountId
    // 有的页可能存不下来，页码跟着各自的图走
    val pages = pdf.pageImages.mapIndexed { index, image -> index + 1 to attachTextbookPageImage(context, image, account) { true } }
    val saved = pages.filter { it.second != null }
    if (saved.isEmpty()) return SharedDocument.Unreadable
    val failed = pages.filter { it.second == null }
    val note = strings.shareScannedPages(saved.joinToString("、") { "${it.first}" }, "${pdf.pageCount}") +
        if (failed.isEmpty()) "" else strings.shareScannedFailed(failed.joinToString("、") { "${it.first}" })
    return SharedDocument.Read(SharedText(title, note), saved.mapNotNull { it.second })
}

/** 整个读进内存；超过 [MAX_DOCUMENT_BYTES] 的返回 null，打不开的返回空。 */
private fun readLimited(context: Context, uri: Uri): ByteArray? {
    val input = context.contentResolver.openInputStream(uri) ?: return ByteArray(0)
    return input.use {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
            if (out.size() > MAX_DOCUMENT_BYTES) return null
        }
        out.toByteArray()
    }
}

private fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment.orEmpty()

/** 读不出像样的文字（二进制、PDF、压缩包、乱码过多）返回 null。 */
private fun readSharedText(context: Context, uri: Uri, html: Boolean): String? {
    val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
        val out = StringBuilder()
        val buffer = CharArray(2048)
        // 多读一个字，拼接时才知道有没有截断
        while (out.length <= MAX_CHARS) {
            val count = reader.read(buffer, 0, minOf(buffer.size, MAX_CHARS + 1 - out.length))
            if (count < 0) break
            out.append(buffer, 0, count)
        }
        out.toString()
    } ?: return null
    if (content.isBlank() || '\u0000' in content || content.startsWith("%PDF") || content.startsWith("PK\u0003\u0004") ||
        content.count { it == '�' } > content.length / 20) return null
    return if (html) android.text.Html.fromHtml(content, android.text.Html.FROM_HTML_MODE_LEGACY).toString() else content
}

private const val MAX_CHARS = 30_000

/** 每段文字前后的换行，和「只导入前多少字」那句话预留的长度。 */
private const val SEPARATOR_CHARS = 3
private const val NOTICE_CHARS = 80
private const val MAX_DOCUMENT_BYTES = 30 * 1024 * 1024
private const val OOXML = "application/vnd.openxmlformats-officedocument."

/** 能读出文字的文档：类型到扩展名。老式 doc、ppt、xls 读不了。 */
internal val DOCUMENT_TYPES = mapOf(
    "application/pdf" to "pdf",
    "${OOXML}wordprocessingml.document" to "docx",
    "${OOXML}presentationml.presentation" to "pptx",
    "${OOXML}spreadsheetml.sheet" to "xlsx",
)
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp")
private val HTML_EXTENSIONS = setOf("html", "htm")
private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "xml") + HTML_EXTENSIONS
