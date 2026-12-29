package com.xjtu.toolbox.browser

import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings

/** 下载提示只携带文件名。地址、Cookie 和 Referer 留在所属的网页会话。 */
sealed interface BrowserDownload {
    data object Ignore : BrowserDownload
    data object Blob : BrowserDownload {
        val message: String get() = WebVpnStrings.current.downloadBlobUnsupported
    }
    data class Http(val fileName: String) : BrowserDownload {
        val startMessage: String
            get() = cleanName(fileName)?.let { WebVpnStrings.current.downloadStartedFile(it) }
                ?: WebVpnStrings.current.downloadStartedGeneric
    }
}

/** 只分类浏览器已触发的下载，来源授权、请求与落盘仍由宿主负责。 */
fun browserDownload(
    url: String,
    controlled: Boolean,
    contentDisposition: String? = null,
    suggestedName: String? = null,
): BrowserDownload {
    if (controlled) return BrowserDownload.Ignore
    if (url.startsWith("blob:")) return BrowserDownload.Blob
    if (!url.startsWith("http://") && !url.startsWith("https://")) return BrowserDownload.Ignore
    val name = dispositionName(contentDisposition) ?: cleanName(suggestedName) ?: pathName(url)
        ?: WebVpnStrings.current.downloadDefaultFileName
    return BrowserDownload.Http(name)
}

fun browserDownloadResult(savedName: String?, recorded: Boolean = true): String {
    val strings = WebVpnStrings.current
    return when {
        savedName == null -> strings.downloadFailed
        !recorded -> strings.downloadSavedRecordFailed
        else -> cleanName(savedName)?.let { strings.downloadSavedFile(it) } ?: strings.downloadSavedGeneric
    }
}

/** 教务处验证码通过后链接仅可请求一次，必须在网页发出 GET 前接管。 */
fun isBrowserOneShotDownload(url: String): Boolean {
    // A fragment or a value embedded in a return URL is not sent as this request's codeValue.
    val request = url.substringBefore('#')
    if (!request.startsWith("https://") && !request.startsWith("http://")) return false
    val path = request.substringBefore('?').substringAfter("://").substringAfter('/', "")
    var attachment = path.substringAfterLast('/').substringBefore(';').equals("download.jsp", ignoreCase = true)
    var hasCode = false
    for (field in request.substringAfter('?', "").splitToSequence('&')) {
        val value = field.substringAfter('=', "")
        when (field.substringBefore('=').lowercase()) {
            "codevalue" -> if (value.isNotBlank()) hasCode = true
            "urltype" -> if (value.endsWith("DownloadAttachUrl", ignoreCase = true)) attachment = true
        }
    }
    return attachment && hasCode
}

/** 真正落盘时以响应头为准，再取请求路径末段，最后才使用浏览器给出的候选名。 */
fun browserDownloadFileName(disposition: String?, url: String, fallback: String, mime: String? = null): String =
    browserDownloadSaveName(dispositionName(disposition) ?: pathName(url) ?: cleanName(fallback) ?: "download", mime)

/** Use the final response type only for missing extensions and server endpoints. Unknown formats still save. */
fun browserDownloadSaveName(suggested: String, mime: String?): String {
    val defaultName = WebVpnStrings.current.downloadDefaultFileName
    val name = cleanName(suggested) ?: defaultName
    val extension = when (mime?.substringBefore(';')?.trim()?.lowercase()) {
        "application/pdf" -> "pdf"
        "application/msword" -> "doc"
        "application/vnd.ms-excel" -> "xls"
        "application/vnd.ms-powerpoint" -> "ppt"
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document" -> "docx"
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -> "xlsx"
        "application/vnd.openxmlformats-officedocument.presentationml.presentation" -> "pptx"
        "image/png" -> "png"
        "image/jpeg" -> "jpg"
        else -> return name
    }
    val stem = when (name.substringAfterLast('.', "").lowercase()) {
        "" -> name.trimEnd('.')
        "jsp", "do", "aspx", "php" -> name.substringBeforeLast('.')
        else -> return name
    }
    if ('.' in stem) return name
    val completed = "${stem.ifBlank { defaultName }}.$extension"
    return if (completed.encodeToByteArray().size <= 255) completed else name
}

// WebView can suggest a URL or a query-bearing endpoint instead of a filename. Replacing
// punctuation with underscores would leave the actual ticket in the toast and file history.
private val privateParameter = Regex(
    """(?:codevalue|ticket|token|signature|sign|sessionid|session|sid|code|state)\s*=""",
    RegexOption.IGNORE_CASE,
)
private val escapedByte = Regex("%[0-9a-fA-F]{2}")

private fun cleanName(raw: String?): String? {
    val name = raw?.trim()?.takeUnless { it.isEmpty() || it == "." || it == ".." } ?: return null
    // Inspect escaped suggestions too, without rewriting percent signs in ordinary filenames.
    var candidate = name
    repeat(3) {
        if ("//" in candidate || '?' in candidate || privateParameter.containsMatchIn(candidate) ||
            ('#' in candidate && '=' in candidate)) return null
        if (!escapedByte.containsMatchIn(candidate)) return safeDocumentName(name)
        candidate = decodeName(candidate) ?: return null
    }
    return null
}

// 路径与 RFC 5987 文件名不是表单字段，字面加号必须保留。
private fun decodeName(raw: String) =
    decodeUrlComponentOrNull(raw.replace("+", "%2B"))?.takeUnless { '\uFFFD' in it }

private fun pathName(url: String): String? {
    val path = url.substringBefore('#').substringBefore('?').substringAfter("://").substringAfter('/', "")
    val last = path.substringAfterLast('/')
    return cleanName(decodeName(last) ?: last)
}

// A quoted filename can itself contain ';', a quoted pair or text resembling another parameter.
private fun dispositionFields(header: String): Sequence<String> = sequence {
    var start = 0
    var quoted = false
    var escaped = false
    for ((index, char) in header.withIndex()) {
        when {
            escaped -> escaped = false
            quoted && char == '\\' -> escaped = true
            char == '"' -> quoted = !quoted
            !quoted && char == ';' -> {
                yield(header.substring(start, index))
                start = index + 1
            }
        }
    }
    if (!quoted) yield(header.substring(start))
}

private val utf8Name = Regex("""UTF-8'[a-z0-9-]*'([^;]+)""", RegexOption.IGNORE_CASE)

private fun dispositionName(header: String?): String? {
    if (header == null) return null
    var plain: String? = null
    for (field in dispositionFields(header)) {
        val value = field.substringAfter('=', "").trim()
        when (field.substringBefore('=').trim().lowercase()) {
            "filename*" -> {
                val encoded = utf8Name.matchEntire(value)?.groupValues?.get(1) ?: continue
                cleanName(decodeName(encoded))?.let { return it }
            }
            "filename" -> if (plain == null) {
                plain = if (value.startsWith('"') && value.endsWith('"')) {
                    value.removeSurrounding("\"").replace("\\\"", "\"").replace("\\\\", "\\")
                } else value
            }
        }
    }
    val raw = plain?.trim() ?: return null
    // 服务器认不出中文时会把名字写成 `????.docx`：换成下划线，扩展名还在。带 `=` 的是网址参数，照旧不用
    val decoded = (decodeName(raw) ?: raw).let { if ('=' in it) it else it.replace('?', '_') }
    // 一些服务器将 UTF-8 文件名直接写入按 Latin-1 读取的响应头。
    if (decoded.all { it.code <= 255 } && decoded.any { it.code >= 128 }) {
        val repaired = ByteArray(decoded.length) { decoded[it].code.toByte() }.decodeToString()
        if ('\uFFFD' !in repaired) return cleanName(repaired)
    }
    return cleanName(decoded)
}

/** File name suggested to a system save dialog. The destination still belongs to the user. */
private fun safeDocumentName(name: String): String {
    val clean = name.map {
        if (it.isISOControl() || it in "\\/:*?\"<>|" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') '_' else it
    }.joinToString("").trim()
    require(clean.isNotEmpty() && clean != "." && clean != "..") { WebVpnStrings.current.downloadInvalidFileName }
    return clean
}
