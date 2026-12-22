package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.platform.keyValueStore
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.Reader

internal fun androidAgentShareStore(): AgentShareStore {
    AccountContext.restoreIfNeeded()
    return shareStore(AccountContext.activeAccountId)
}

private fun shareStore(account: String?): AgentShareStore {
    val prefs = AgentShareStore.accountPreferences(account)
        ?: keyValueStore("agent_shares" + AccountContext.suffixFor(account))
    return AgentShareStore(prefs, deleteImages = { paths -> paths.forEach { File(it).delete() } })
}

internal data class ImportedAgentShare(val text: String, val images: List<String>, val unsupported: Boolean) {
    val hasContent get() = text.isNotBlank() || images.isNotEmpty()
}

/** 在启动异步读取前捕获接收人。图片目录与材料索引始终使用同一账号。 */
internal class AndroidShareOwner {
    private val epoch = AccountContext.switchEpoch
    private val account = AccountContext.activeAccountId
    private val generation = DemoOptions.generation

    private fun current() = epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId &&
        generation == DemoOptions.generation && !DemoOptions.isActive()

    suspend fun importMaterial(context: Context, text: String, uris: List<String>, mime: String?): ImportedAgentShare? =
        receive { images ->
            readAgentShare(context, text, uris, mime, images, AccountContext.suffixFor(account), ::current)
        }

    internal suspend fun receive(read: suspend (MutableList<String>) -> ImportedAgentShare): ImportedAgentShare? {
        if (!current()) return null
        // 切回主线程前取消时 withContext 会丢弃返回值，清理清单必须留在调度边界外。
        val images = mutableListOf<String>()
        var saved = false
        try {
            val material = withContext(Dispatchers.IO) { read(images) }
            currentCoroutineContext().ensureActive()
            if (!current()) return null
            if (!material.hasContent) return material
            DemoOptions.publishIfCurrent(generation) {
                saved = AgentShareInbox.receive({ shareStore(account) }, material.text, material.images, ::current)
            }
            return material.takeIf { saved && current() }
        } finally {
            if (!saved) images.forEach { File(it).delete() }
        }
    }
}

/**
 * 把分享或拖入的附件读成文字与图片。类型先看提供方、再看文件名；
 * 两者都说不清（空或 octet-stream，QQ 等常见）时先按图片解码，不行再按文本读。
 */
private suspend fun readAgentShare(
    context: Context, text: String, uris: List<String>, mime: String?,
    images: MutableList<String>, suffix: String, current: () -> Boolean,
): ImportedAgentShare {
    val texts = mutableListOf(text)
    var unsupported = false
    for (raw in uris) {
        currentCoroutineContext().ensureActive()
        if (!current()) break
        val uri = Uri.parse(raw)
        try {
            val type = (context.contentResolver.getType(uri) ?: mime).orEmpty().lowercase()
            val name = displayName(context, uri)
            val extension = name.substringAfterLast('.', "").lowercase()
            val isImage = type.startsWith("image/") || extension in IMAGE_EXTENSIONS
            val isText = type.startsWith("text/") || type == "message/rfc822" || extension in TEXT_EXTENSIONS
            val unknown = !isImage && !isText && (type.isEmpty() || type == "application/octet-stream" || type == "*/*")
            val image = if (isImage || unknown) {
                attachAgentImage(context, uri, agentImageDir(context, suffix), current)
            } else null
            val content = if (image == null && (isText || unknown)) readSharedText(context, uri, html = type == "text/html" || extension in HTML_EXTENSIONS) else null
            when {
                image != null -> images += image
                content != null -> texts += content
                else -> unsupported = true
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { unsupported = true }
    }
    return ImportedAgentShare(com.xjtu.toolbox.nav.SharedMaterialText.limit(texts.filter { it.isNotBlank() }.joinToString("\n\n")), images, unsupported)
}

private fun displayName(context: Context, uri: Uri): String = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
        if (it.moveToFirst()) it.getString(0) else null
    }
}.getOrNull() ?: uri.lastPathSegment.orEmpty()

/** 读不出像样的文字（二进制、PDF、压缩包、乱码过多）返回 null。 */
private fun readSharedText(context: Context, uri: Uri, html: Boolean): String? {
    val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)
        ?.use(::readSharedTextPrefix) ?: return null
    if (content.isBlank() || '\u0000' in content || content.startsWith("%PDF") || content.startsWith("PK\u0003\u0004") ||
        content.count { it == '�' } > content.length / 20) return null
    return if (html) android.text.Html.fromHtml(content, android.text.Html.FROM_HTML_MODE_LEGACY).toString() else content
}

/** 多读一个 UTF-16 码元，供共享截断逻辑判断上限是否落在代理对中间。 */
internal fun readSharedTextPrefix(reader: Reader): String {
    val out = StringBuilder()
    val buffer = CharArray(2048)
    while (out.length < MAX_CHARS + 1) {
        val count = reader.read(buffer, 0, minOf(buffer.size, MAX_CHARS + 1 - out.length))
        if (count < 0) break
        out.append(buffer, 0, count)
    }
    return com.xjtu.toolbox.nav.SharedMaterialText.limit(out.toString())
}

private const val MAX_CHARS = com.xjtu.toolbox.nav.SharedMaterialText.MAX_CHARS
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif", "heic", "heif", "bmp")
private val HTML_EXTENSIONS = setOf("html", "htm")
private val TEXT_EXTENSIONS = setOf("txt", "md", "csv", "json", "xml") + HTML_EXTENSIONS
