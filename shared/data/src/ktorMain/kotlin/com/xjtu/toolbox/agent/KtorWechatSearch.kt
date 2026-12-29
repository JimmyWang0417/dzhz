// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.html.dom.HtmlDom
import com.xjtu.toolbox.html.dom.HtmlElement
import com.xjtu.toolbox.html.dom.HtmlText
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.collapseWhitespace
import com.xjtu.toolbox.util.safeStringOrNull
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.cookies.AcceptAllCookiesStorage
import io.ktor.client.plugins.cookies.CookiesStorage
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Cookie
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import io.ktor.http.encodedPath
import io.ktor.http.isSuccess
import io.ktor.http.parseQueryString
import io.ktor.http.parseUrl
import io.ktor.http.renderCookieHeader
import io.ktor.http.setCookie
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Pure-KMP public HTTP(S) SSRF guard, redirect rules, Sogou/WeChat URL matchers,
 * HTML-to-text extraction, and CAPTCHA/block detection shared by `ktorMain` web tools.
 */
object KtorAgentWebPolicy {

    const val HTML_READ_BYTES = 8L * 1024 * 1024
    const val MARKDOWN_CHARS = 16_000
    const val MAX_REDIRECTS = 5
    const val MAX_URL_LENGTH = 8_192
    const val BLOCKED_MESSAGE = "拒绝访问非公开 HTTP(S) 地址"

    private val BINARY_TYPES = listOf(
        "application/pdf", "application/zip", "application/gzip", "application/octet-stream",
        "application/x-rar", "application/msword", "application/vnd.",
        "image/", "audio/", "video/", "font/",
    )

    private val SCHEME_PREFIX = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*:""")
    private val HEX_PART = Regex("""^0[xX][0-9a-fA-F]*$""")
    private val DIGIT_PART = Regex("""^[0-9]+$""")
    private val REDIRECT_STATUSES = setOf(
        HttpStatusCode.MovedPermanently.value,
        HttpStatusCode.Found.value,
        HttpStatusCode.SeeOther.value,
        HttpStatusCode.TemporaryRedirect.value,
        HttpStatusCode.PermanentRedirect.value,
    )

    /** Parse and validate [raw] as a public HTTP(S) URL (literal IP and hostname rules only). */
    fun parsePublicHttpUrl(raw: String): Url? {
        val trimmed = raw.trim()
        if (!hasPublicHttpUrlShape(trimmed)) return null
        val parsed = parseUrl(trimmed) ?: return null
        return parsed.takeIf(::isAllowedParsedHttpUrl)
    }

    private fun hasPublicHttpUrlShape(trimmed: String): Boolean {
        if (trimmed.isEmpty() || trimmed.length > MAX_URL_LENGTH) return false
        if (trimmed.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return false
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val afterScheme = trimmed.substringAfter("://", "")
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        if (authority.isEmpty() || '@' in authority || '%' in authority) return false
        val rawHost = extractHostFromAuthority(authority) ?: return false
        return !isBlockedHost(rawHost)
    }

    private fun isAllowedParsedHttpUrl(parsed: Url): Boolean {
        val http = parsed.protocol == URLProtocol.HTTP || parsed.protocol == URLProtocol.HTTPS
        val noCreds = parsed.user.isNullOrEmpty() && parsed.password.isNullOrEmpty()
        val host = parsed.host
        return http && noCreds && host.isNotBlank() && '%' !in host && !isBlockedHost(host)
    }

    fun isPublicHttpUrl(raw: String): Boolean = parsePublicHttpUrl(raw) != null

    /**
     * Validate [raw] against static SSRF rules and, if [resolveHost] is provided and the host is a domain name,
     * verify every resolved IP address is public.
     */
    suspend fun requirePublicHttpUrl(
        raw: String,
        resolveHost: (suspend (host: String) -> List<String>)? = null,
    ): Url {
        val parsed = parsePublicHttpUrl(raw) ?: throw IllegalArgumentException(BLOCKED_MESSAGE)
        if (resolveHost != null) {
            val host = normalizeHost(parsed.host) ?: throw IllegalArgumentException(BLOCKED_MESSAGE)
            if (!isIpLiteral(host)) {
                val resolved = resolveHost(host)
                if (resolved.isEmpty() || resolved.any { isNonPublicIpLiteral(it) }) {
                    throw IllegalArgumentException(BLOCKED_MESSAGE)
                }
            }
        }
        return parsed
    }

    /** Return true if [host] is empty, local/internal, malformed, or a non-public IP literal. */
    fun isBlockedHost(host: String): Boolean {
        val raw = host.trim()
        if (raw.isEmpty() || '%' in raw || raw.any { it.isISOControl() || it.isWhitespace() || it in "/\\?#@ " }) {
            return true
        }
        val hasOpenBracket = raw.startsWith('[')
        val hasCloseBracket = raw.endsWith(']')
        if (hasOpenBracket != hasCloseBracket) return true
        val unbracketed = if (hasOpenBracket) raw.substring(1, raw.length - 1) else raw
        if ('[' in unbracketed || ']' in unbracketed) return true

        val normalized = normalizeHost(unbracketed) ?: return true
        if (normalized == "localhost" ||
            normalized.endsWith(".localhost") ||
            normalized.endsWith(".local") ||
            normalized.endsWith(".internal")
        ) return true

        if (':' in normalized) {
            val v6 = parseIpv6Bytes(normalized) ?: return true
            return isNonPublicIpv6(v6)
        }

        val ipv4Check = classifyIpv4Literal(normalized)
        when (ipv4Check) {
            is Ipv4Check.Valid -> return isNonPublicIpv4(ipv4Check.bytes)
            Ipv4Check.InvalidLiteral -> return true
            Ipv4Check.NotIpLiteral -> Unit
        }

        // Single-label non-IPv6 hosts cannot be public Internet sites.
        if ('.' !in normalized || normalized.startsWith('.') || normalized.contains("..")) return true
        return false
    }

    /** Check an IP literal string returned by DNS resolution. Fails closed on unparseable values. */
    fun isNonPublicIpLiteral(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || '%' in trimmed) return true
        val hasOpen = trimmed.startsWith('[')
        val hasClose = trimmed.endsWith(']')
        if (hasOpen != hasClose) return true
        val unbracketed = if (hasOpen) trimmed.substring(1, trimmed.length - 1) else trimmed
        if ('[' in unbracketed || ']' in unbracketed) return true
        if (':' in unbracketed) {
            val v6 = parseIpv6Bytes(unbracketed) ?: return true
            return isNonPublicIpv6(v6)
        }
        val v4 = (classifyIpv4Literal(unbracketed.trimEnd('.')) as? Ipv4Check.Valid)?.bytes ?: return true
        return isNonPublicIpv4(v4)
    }

    fun isRedirectStatus(statusCode: Int): Boolean = statusCode in REDIRECT_STATUSES

    /** Resolve a redirect `Location` or relative href against [baseUrl], rejecting non-HTTP(S) schemes. */
    fun resolveHttpUrl(baseUrl: String, location: String): String? {
        val loc = location.trim()
        if (loc.isEmpty() || loc.length > MAX_URL_LENGTH) return null
        if (loc.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
        if (loc.startsWith("#")) return null
        val base = parseUrl(baseUrl) ?: return null
        if (base.protocol != URLProtocol.HTTP && base.protocol != URLProtocol.HTTPS) return null

        val candidate = when {
            loc.startsWith("http://", ignoreCase = true) || loc.startsWith("https://", ignoreCase = true) -> loc
            loc.startsWith("//") -> "${base.protocol.name}:$loc"
            SCHEME_PREFIX.containsMatchIn(loc) -> return null
            loc.startsWith("?") -> {
                val queryPart = loc.substring(1).substringBefore('#')
                URLBuilder(base).apply {
                    encodedParameters.clear()
                    fragment = ""
                    if (queryPart.isNotEmpty()) {
                        encodedParameters.appendAll(parseQueryString(queryPart, decode = false))
                    }
                }.buildString()
            }
            loc.startsWith("/") -> {
                val pathPart = loc.substringBefore('?').substringBefore('#')
                val queryPart = loc.substringAfter('?', "").substringBefore('#')
                URLBuilder(base).apply {
                    encodedParameters.clear()
                    fragment = ""
                    encodedPath = normalizePath(pathPart)
                    if (queryPart.isNotEmpty()) {
                        encodedParameters.appendAll(parseQueryString(queryPart, decode = false))
                    }
                }.buildString()
            }
            else -> {
                val baseDir = base.encodedPath.let { p ->
                    val slash = p.lastIndexOf('/')
                    if (slash >= 0) p.substring(0, slash + 1) else "/"
                }
                val pathPart = loc.substringBefore('?').substringBefore('#')
                val queryPart = loc.substringAfter('?', "").substringBefore('#')
                URLBuilder(base).apply {
                    encodedParameters.clear()
                    fragment = ""
                    encodedPath = normalizePath(baseDir + pathPart)
                    if (queryPart.isNotEmpty()) {
                        encodedParameters.appendAll(parseQueryString(queryPart, decode = false))
                    }
                }.buildString()
            }
        }
        return candidate
    }

    fun isBinaryContentType(contentType: String?): Boolean {
        val t = contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
        if (t.isEmpty()) return false
        if (t.startsWith("text/")) return false
        if (t.contains("html") || t.contains("xml") || t.contains("json") || t.contains("javascript") || t.contains("rss")) {
            return false
        }
        return BINARY_TYPES.any { t.startsWith(it) }
    }

    fun looksLikeCaptcha(body: String): Boolean {
        val t = body.lowercase()
        return t.contains("captcha") ||
            t.contains("geetest") ||
            t.contains("recaptcha") ||
            t.contains("antispider") ||
            t.contains("sg_anti") ||
            t.contains("验证码") ||
            t.contains("滑动验证") ||
            t.contains("请完成验证") ||
            t.contains("访问过于频繁") ||
            t.contains("unusual traffic") ||
            (t.contains("enable javascript") && t.contains("challenge"))
    }

    fun looksLikeWeChatBlock(html: String): Boolean {
        val t = html.lowercase()
        if (t.contains("环境异常") || t.contains("请在微信客户端打开链接") || t.contains("该内容已被发布者删除")) {
            return true
        }
        if (!t.contains("js_content") && !t.contains("rich_media")) return false
        val text = findArticleContainer(HtmlDom.parseDocument(html))?.text()?.trim().orEmpty()
        return text.length < 40
    }

    fun isWeChatUrl(raw: String): Boolean {
        val host = parseUrl(raw.trim())?.host?.trimEnd('.')?.lowercase().orEmpty()
        return host == "mp.weixin.qq.com"
    }

    fun isSogouJumpUrl(raw: String): Boolean {
        val parsed = parseUrl(raw.trim()) ?: return false
        val host = parsed.host.trimEnd('.').lowercase()
        if (host != "sogou.com" && !host.endsWith(".sogou.com")) return false
        val path = parsed.encodedPath.lowercase()
        val query = parsed.encodedQuery
        return path.contains("/link") || query.contains("url=")
    }

    /**
     * Sogou WeChat result links append `k`/`h` on normal click navigation (WechatSogou #235).
     */
    fun withSogouClickParams(url: String, k: Int? = null, extraOffset: Int = 15): String {
        if (url.contains("&k=") || !url.contains("url=")) return url
        val a = url.indexOf("url=")
        val b = (k ?: (1..100).random()).coerceIn(1, 100)
        val idx = a + extraOffset + b
        if (idx !in url.indices) return url
        return "$url&k=$b&h=${url[idx]}"
    }

    fun truncateMarkdown(content: String, maxLength: Int = MARKDOWN_CHARS): String {
        if (content.length <= maxLength) return content
        return content.take(maxLength) +
            "\n..._This content has been truncated to stay below $maxLength characters_...\n"
    }

    /** Extract the article title from HTML `<title>` (or `#activity-name` / `.rich_media_title` fallback). */
    fun extractTitle(html: String): String {
        val doc = HtmlDom.parseDocument(html)
        doc.selectFirst("title")?.text()?.collapseWhitespace()?.takeIf { it.isNotBlank() }?.let { return it }
        doc.elements().firstOrNull {
            it.attr("id") == "activity-name" || it.hasClass("rich_media_title")
        }?.text()?.collapseWhitespace()?.takeIf { it.isNotBlank() }?.let { return it }
        return ""
    }

    /**
     * Pure-Kotlin HTML-to-readable-text/markdown extractor.
     * Prefers `#js_content`, `#page-content`, or `.rich_media_content` when it contains at least 40 chars of text.
     */
    fun extractArticleText(html: String, baseUrl: String = ""): String {
        val doc = HtmlDom.parseDocument(html)
        val wechat = findArticleContainer(doc)
        val text = if (wechat != null && wechat.text().trim().length >= 40) {
            renderReadableText(wechat, baseUrl, WECHAT_SKIP_TAGS)
        } else {
            val body = doc.selectFirst("body") ?: doc
            renderReadableText(body, baseUrl, PAGE_SKIP_TAGS)
        }
        return normalizeLines(text)
    }

    private fun findArticleContainer(doc: HtmlElement): HtmlElement? = doc.elements().firstOrNull {
        it.attr("id") == "js_content" || it.attr("id") == "page-content" || it.hasClass("rich_media_content")
    }

    private fun renderReadableText(root: HtmlElement, baseUrl: String, skipTags: Set<String>): String = buildString {
        appendReadable(root, baseUrl, skipTags, insidePre = false)
    }

    private fun StringBuilder.appendReadable(
        element: HtmlElement,
        baseUrl: String,
        skipTags: Set<String>,
        insidePre: Boolean,
    ) {
        val preserve = insidePre || element.tag == "pre"
        for (child in element.childNodes()) {
            when (child) {
                is HtmlText -> appendReadableText(child, preserve)
                is HtmlElement -> if (child.tag !in skipTags) {
                    appendReadableElement(child, baseUrl, skipTags, preserve)
                }
            }
        }
    }

    private fun StringBuilder.appendReadableText(child: HtmlText, preserve: Boolean) {
        if (preserve) {
            append(child.wholeText.replace("\u200B", "").replace("\u00AD", ""))
        } else {
            appendNormalizedInline(child.wholeText)
        }
    }

    private fun StringBuilder.appendReadableElement(
        child: HtmlElement,
        baseUrl: String,
        skipTags: Set<String>,
        preserve: Boolean,
    ) {
        when (val tag = child.tag) {
            "br" -> append('\n')
            "tr" -> appendTableRow(child, baseUrl, skipTags, preserve)
            "td", "th" -> {
                if (isNotEmpty() && !endsWith('\n') && !endsWith(" | ")) append(" | ")
                appendReadable(child, baseUrl, skipTags, preserve)
            }
            "li" -> {
                ensureLineBreak()
                append("- ")
                appendReadable(child, baseUrl, skipTags, preserve)
                ensureLineBreak()
            }
            "a" -> appendLink(child, baseUrl, skipTags, preserve)
            else -> if (tag in HEADING_TAGS || tag in BLOCK_TAGS) {
                ensureParagraphBreak()
                appendReadable(child, baseUrl, skipTags, preserve)
                ensureParagraphBreak()
            } else {
                appendReadable(child, baseUrl, skipTags, preserve)
            }
        }
    }

    private fun StringBuilder.appendTableRow(
        row: HtmlElement,
        baseUrl: String,
        skipTags: Set<String>,
        preserve: Boolean,
    ) {
        ensureLineBreak()
        val cells = row.childNodes().filterIsInstance<HtmlElement>()
            .filter { (it.tag == "td" || it.tag == "th") && it.tag !in skipTags }
        if (cells.isEmpty()) {
            appendReadable(row, baseUrl, skipTags, preserve)
            ensureLineBreak()
            return
        }
        cells.forEachIndexed { index, cell ->
            if (index > 0) append(" | ")
            val text = buildString { appendReadable(cell, baseUrl, skipTags, preserve) }.collapseWhitespace()
            append(text)
        }
        ensureLineBreak()
    }

    private fun StringBuilder.appendLink(
        child: HtmlElement,
        baseUrl: String,
        skipTags: Set<String>,
        preserve: Boolean,
    ) {
        val label = buildString { appendReadable(child, baseUrl, skipTags, preserve) }.collapseWhitespace()
        if (label.isEmpty()) return
        val rawHref = child.attr("href").trim()
        val resolved = resolveLinkHref(baseUrl, rawHref)
        if (resolved != null && isPublicHttpUrl(resolved) && resolved != label) {
            append("[$label]($resolved)")
        } else {
            append(label)
        }
    }

    private fun resolveLinkHref(baseUrl: String, rawHref: String): String? {
        if (baseUrl.isNotBlank() && rawHref.isNotEmpty()) return resolveHttpUrl(baseUrl, rawHref)
        val http = rawHref.startsWith("http://", ignoreCase = true) || rawHref.startsWith("https://", ignoreCase = true)
        return rawHref.takeIf { http }
    }

    private fun StringBuilder.appendNormalizedInline(raw: String) {
        for (ch in raw) {
            when {
                ch == '\u200B' || ch == '\u00AD' -> Unit
                ch == '\u00A0' || ch.isWhitespace() -> {
                    if (isNotEmpty() && last() != ' ' && last() != '\n') append(' ')
                }
                else -> append(ch)
            }
        }
    }

    private fun StringBuilder.ensureLineBreak() {
        while (isNotEmpty() && last() == ' ') deleteAt(length - 1)
        if (isNotEmpty() && last() != '\n') append('\n')
    }

    private fun StringBuilder.ensureParagraphBreak() {
        while (isNotEmpty() && last() == ' ') deleteAt(length - 1)
        if (isEmpty()) return
        if (!endsWith("\n\n")) {
            if (last() != '\n') append('\n')
            append('\n')
        }
    }

    private fun normalizeLines(raw: String): String =
        raw.lineSequence()
            .map { it.trim() }
            .joinToString("\n")
            .replace(MULTI_NEWLINE, "\n\n")
            .trim()

    private fun extractHostFromAuthority(authority: String): String? {
        if (authority.startsWith('[')) {
            val end = authority.indexOf(']')
            if (end < 0) return null
            val rest = authority.substring(end + 1)
            if (rest.isNotEmpty() && !rest.startsWith(':')) return null
            if (rest.startsWith(':') && rest.drop(1).let { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return null
            return authority.substring(0, end + 1)
        }
        val colonCount = authority.count { it == ':' }
        if (colonCount > 1) return null
        if (colonCount == 1) {
            val host = authority.substringBefore(':')
            val port = authority.substringAfter(':')
            if (port.isEmpty() || port.any { it !in '0'..'9' }) return null
            return host.ifEmpty { null }
        }
        return authority
    }

    private fun normalizeHost(unbracketed: String): String? {
        val stripped = unbracketed.lowercase().trimEnd('.')
        return stripped.ifEmpty { null }
    }

    private fun isIpLiteral(normalizedHost: String): Boolean {
        if (':' in normalizedHost) return parseIpv6Bytes(normalizedHost) != null
        return classifyIpv4Literal(normalizedHost) is Ipv4Check.Valid
    }

    private sealed interface Ipv4Check {
        class Valid(val bytes: ByteArray) : Ipv4Check
        data object InvalidLiteral : Ipv4Check
        data object NotIpLiteral : Ipv4Check
    }

    /**
     * Parse decimal, octal, hex, and abbreviated inet_aton-style IPv4 literals.
     * Any host whose labels are all numeric/hex-like but fail strict parsing returns [Ipv4Check.InvalidLiteral].
     */
    private fun classifyIpv4Literal(host: String): Ipv4Check {
        val parts = host.split('.')
        if (parts.isEmpty()) return Ipv4Check.InvalidLiteral
        if (parts.any { it.isEmpty() }) return Ipv4Check.InvalidLiteral
        val allNumericLike = parts.all { HEX_PART.matches(it) || DIGIT_PART.matches(it) }
        if (!allNumericLike) return Ipv4Check.NotIpLiteral
        if (parts.size > 4) return Ipv4Check.InvalidLiteral

        val values = LongArray(parts.size)
        for (i in parts.indices) {
            val parsed = parseInetAtonPart(parts[i]) ?: return Ipv4Check.InvalidLiteral
            values[i] = parsed
        }
        for (i in 0 until parts.size - 1) {
            if (values[i] !in 0L..255L) return Ipv4Check.InvalidLiteral
        }
        val lastMax = when (parts.size) {
            1 -> 0xFFFFFFFFL
            2 -> 0xFFFFFFL
            3 -> 0xFFFFL
            else -> 0xFFL
        }
        val lastVal = values.last()
        if (lastVal !in 0L..lastMax) return Ipv4Check.InvalidLiteral

        val combined = when (parts.size) {
            1 -> lastVal
            2 -> (values[0] shl 24) or lastVal
            3 -> (values[0] shl 24) or (values[1] shl 16) or lastVal
            else -> (values[0] shl 24) or (values[1] shl 16) or (values[2] shl 8) or lastVal
        }
        return Ipv4Check.Valid(
            byteArrayOf(
                ((combined shr 24) and 0xFFL).toByte(),
                ((combined shr 16) and 0xFFL).toByte(),
                ((combined shr 8) and 0xFFL).toByte(),
                (combined and 0xFFL).toByte(),
            ),
        )
    }

    private fun parseInetAtonPart(part: String): Long? = when {
        part.startsWith("0x", ignoreCase = true) -> {
            val hex = part.substring(2)
            if (hex.isEmpty() || hex.length > 8) null else hex.toLongOrNull(16)
        }
        part.length > 1 && part[0] == '0' -> {
            if (part.any { it !in '0'..'7' } || part.length > 12) null else part.toLongOrNull(8)
        }
        else -> {
            if (part.length > 10) null else part.toLongOrNull(10)
        }
    }

    private fun parseStrictDottedIpv4(text: String): ByteArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0..3) {
            val p = parts[i]
            if (p.isEmpty() || (p.length > 1 && p[0] == '0') || p.any { it !in '0'..'9' }) return null
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            out[i] = n.toByte()
        }
        return out
    }

    internal fun parseIpv6Bytes(raw: String): ByteArray? {
        val text = raw.lowercase()
        if (text.isEmpty() || '%' in text) return null
        val halves = text.split("::")
        if (halves.size > 2) return null

        val left = if (halves[0].isEmpty()) emptyList() else halves[0].split(':')
        val right = if (halves.size == 2 && halves[1].isNotEmpty()) halves[1].split(':') else emptyList()

        val leftWords = parseHextets(left, allowTrailingIpv4 = halves.size == 1) ?: return null
        val rightWords = if (halves.size == 2) {
            parseHextets(right, allowTrailingIpv4 = true) ?: return null
        } else {
            emptyList()
        }

        val words = if (halves.size == 2) {
            val missing = 8 - leftWords.size - rightWords.size
            if (missing < 1) return null
            leftWords + List(missing) { 0 } + rightWords
        } else {
            if (leftWords.size != 8) return null
            leftWords
        }

        val bytes = ByteArray(16)
        for (i in 0..7) {
            bytes[i * 2] = ((words[i] shr 8) and 0xFF).toByte()
            bytes[i * 2 + 1] = (words[i] and 0xFF).toByte()
        }
        return bytes
    }

    private fun parseHextets(parts: List<String>, allowTrailingIpv4: Boolean): List<Int>? {
        val out = ArrayList<Int>(parts.size + 1)
        for ((index, part) in parts.withIndex()) {
            if (part.isEmpty()) return null
            if ('.' in part) {
                if (!allowTrailingIpv4 || index != parts.lastIndex) return null
                val v4 = parseStrictDottedIpv4(part) ?: return null
                out += ((v4[0].toInt() and 0xFF) shl 8) or (v4[1].toInt() and 0xFF)
                out += ((v4[2].toInt() and 0xFF) shl 8) or (v4[3].toInt() and 0xFF)
            } else {
                if (part.length > 4 || part.any { it !in '0'..'9' && it !in 'a'..'f' }) return null
                out += part.toInt(16)
            }
        }
        return out
    }

    private fun isNonPublicIpv4(b: ByteArray): Boolean {
        val a = b[0].toInt() and 0xFF
        val c = b[1].toInt() and 0xFF
        val d = b[2].toInt() and 0xFF
        return isSpecialIpv4FirstOctet(a) || isPrivateOrCarrierIpv4(a, c) || isReservedIpv4Prefix(a, c, d)
    }

    private fun isSpecialIpv4FirstOctet(a: Int): Boolean =
        a == 0 || a == 10 || a == 127 || a >= 224

    private fun isPrivateOrCarrierIpv4(a: Int, c: Int): Boolean =
        a == 100 && c in 64..127 ||
            a == 169 && c == 254 ||
            a == 172 && c in 16..31 ||
            a == 192 && c == 168

    private fun isReservedIpv4Prefix(a: Int, c: Int, d: Int): Boolean =
        a == 192 && c == 0 && (d == 0 || d == 2) ||
            a == 198 && (c == 18 || c == 19) ||
            a == 198 && c == 51 && d == 100 ||
            a == 203 && c == 0 && d == 113

    private fun isNonPublicIpv6(b: ByteArray): Boolean {
        val b0 = b[0].toInt() and 0xFF
        val b1 = b[1].toInt() and 0xFF
        if (isUnspecifiedOrLoopbackIpv6(b)) return true
        if (isScopedOrDocIpv6(b, b0, b1)) return true
        return isEmbeddedIpv4NonPublic(b, b0, b1)
    }

    private fun isUnspecifiedOrLoopbackIpv6(b: ByteArray): Boolean =
        (0 until 15).all { b[it] == 0.toByte() } && (b[15] == 0.toByte() || b[15] == 1.toByte())

    private fun isScopedOrDocIpv6(b: ByteArray, b0: Int, b1: Int): Boolean {
        val b2 = b[2].toInt() and 0xFF
        val b3 = b[3].toInt() and 0xFF
        return b0 and 0xFE == 0xFC ||
            b0 == 0xFE && b1 and 0xC0 == 0x80 ||
            b0 == 0xFF ||
            b0 == 0x20 && b1 == 0x01 && b2 == 0x0D && b3 == 0xB8
    }

    private fun isEmbeddedIpv4NonPublic(b: ByteArray, b0: Int, b1: Int): Boolean {
        if ((0 until 10).all { b[it] == 0.toByte() } && isMappedOrCompatPrefix(b)) {
            return isNonPublicIpv4(b.copyOfRange(12, 16))
        }
        val b2 = b[2].toInt() and 0xFF
        val b3 = b[3].toInt() and 0xFF
        if (b0 == 0x00 && b1 == 0x64 && b2 == 0xFF && b3 == 0x9B && (4 until 12).all { b[it] == 0.toByte() }) {
            return isNonPublicIpv4(b.copyOfRange(12, 16))
        }
        return b0 == 0x20 && b1 == 0x02 && isNonPublicIpv4(b.copyOfRange(2, 6))
    }

    private fun isMappedOrCompatPrefix(b: ByteArray): Boolean {
        val b10 = b[10].toInt() and 0xFF
        val b11 = b[11].toInt() and 0xFF
        return b10 == 0xFF && b11 == 0xFF || b10 == 0 && b11 == 0
    }

    private fun normalizePath(path: String): String {
        val absolute = path.startsWith('/')
        val trailingSlash = path.endsWith('/') && path.length > 1
        val resolved = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (resolved.isNotEmpty()) resolved.removeLast()
                else -> resolved.addLast(segment)
            }
        }
        val joined = resolved.joinToString("/")
        return buildString {
            if (absolute || joined.isEmpty()) append('/')
            append(joined)
            if (trailingSlash && joined.isNotEmpty()) append('/')
        }
    }

    private val MULTI_NEWLINE = Regex("""\n{3,}""")
    private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
    private val BLOCK_TAGS = setOf(
        "p", "div", "section", "article", "blockquote", "pre", "ul", "ol", "table", "tr", "hr", "figure", "figcaption",
    )
    private val WECHAT_SKIP_TAGS = setOf("script", "style", "noscript", "iframe", "svg")
    private val PAGE_SKIP_TAGS = setOf("script", "style", "nav", "footer", "header", "noscript", "iframe", "svg")
}

/**
 * Pure-KMP `wechat_search` implementation using Sogou WeChat search and an isolated in-memory cookie jar.
 *
 * Callers passing a custom [client] must configure `followRedirects = false` (and no shared cookie plugin),
 * because redirects are followed manually with per-hop SSRF validation.
 */
class KtorWechatSearch(
    private val client: HttpClient = defaultClient,
    private val resolveHost: (suspend (host: String) -> List<String>)? = null,
    private val current: () -> Boolean = { true },
    private val cookieStorage: CookiesStorage = AcceptAllCookiesStorage(),
) : AgentTools {

    override val toolDefinitions: String by lazy {
        JsonArray(
            listOf(
                buildJsonObject {
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", TOOL_NAME)
                        put(
                            "description",
                            "搜微信公众号文章（搜狗微信），返回标题、链接、摘要，正文用 web_fetch 读。收录不全且有延迟，近几天的常搜不到。",
                        )
                        put("parameters", buildJsonObject {
                            put("type", "object")
                            put("properties", buildJsonObject {
                                put("query", buildJsonObject {
                                    put("type", "string")
                                    put("description", "关键词。")
                                })
                                put("limit", buildJsonObject {
                                    put("type", "integer")
                                    put("description", "条数，默认 8，上限 $MAX_RESULTS。")
                                })
                            })
                            put("required", JsonArray(listOf(JsonPrimitive("query"))))
                        })
                    })
                },
            ),
        ).toString()
    }

    override fun rateLimitKeyOf(toolName: String): String? = if (toolName == TOOL_NAME) "wechat" else null

    override fun isExternalSource(toolName: String): Boolean = toolName == TOOL_NAME

    override fun runsInParallel(toolName: String): Boolean = toolName == TOOL_NAME

    override fun approvalFor(toolName: String, argsJson: String, context: ToolCallContext): ToolApproval? {
        if (toolName != TOOL_NAME || !context.tainted) return null
        val query = runCatching { AppJson.parseToJsonElement(argsJson).jsonObject["query"].safeStringOrNull() }
            .getOrNull().orEmpty()
        return ToolApproval("允许小岱搜索公众号文章？", "搜索：$query", ToolApproval.Kind.OUTBOUND)
    }

    override suspend fun execute(name: String, argsJson: String): String {
        if (name != TOOL_NAME) return ToolReply.notFound("tool", name)
        val args = runCatching { AppJson.parseToJsonElement(argsJson.ifBlank { "{}" }).jsonObject }
            .getOrDefault(JsonObject(emptyMap()))
        return search(
            query = args["query"].safeStringOrNull().orEmpty().trim(),
            limit = args["limit"].safeStringOrNull()?.toDoubleOrNull()?.toInt() ?: 8,
        )
    }

    /**
     * Read Sogou jump links and `mp.weixin.qq.com` articles with WeChat UA.
     * Returns `null` for non-Sogou/non-WeChat URLs so [KtorDeepSeekWebTools] can delegate them to DeepSeek Fetch.
     */
    suspend fun readArticle(url: String): String? {
        if (!KtorAgentWebPolicy.isSogouJumpUrl(url) && !KtorAgentWebPolicy.isWeChatUrl(url)) return null
        return withContext(Dispatchers.IO) {
            try {
                requireCurrent()
                KtorAgentWebPolicy.requirePublicHttpUrl(url, resolveHost)
                var page = get(KtorAgentWebPolicy.withSogouClickParams(url), WECHAT_UA)
                if (page is FetchResult.Blocked) {
                    return@withContext ToolReply.failed("web_fetch", page.reason)
                }
                if (page is FetchResult.Failed && page.reason == "captcha_or_blocked") {
                    return@withContext ToolReply.failed("web_fetch", page.reason)
                }
                if (page !is FetchResult.Ok && KtorAgentWebPolicy.isSogouJumpUrl(url)) {
                    val second = get(KtorAgentWebPolicy.withSogouClickParams(url, extraOffset = 28), WECHAT_UA)
                    page = if (second is FetchResult.Ok || second is FetchResult.Blocked) second else get(url, APP_UA)
                }
                when (val result = page) {
                    is FetchResult.Blocked -> return@withContext ToolReply.failed("web_fetch", result.reason)
                    is FetchResult.Failed -> return@withContext ToolReply.failed("web_fetch", result.reason)
                    is FetchResult.Ok -> {
                        if (KtorAgentWebPolicy.looksLikeCaptcha(result.page.html)) {
                            return@withContext ToolReply.failed("web_fetch", "captcha_or_blocked")
                        }
                        if (KtorAgentWebPolicy.looksLikeWeChatBlock(result.page.html)) {
                            return@withContext ToolReply.failed("web_fetch", "wechat_blocked")
                        }
                        val title = KtorAgentWebPolicy.extractTitle(result.page.html).ifBlank { result.page.finalUrl }
                        val body = KtorAgentWebPolicy.truncateMarkdown(
                            KtorAgentWebPolicy.extractArticleText(result.page.html, result.page.finalUrl),
                        ).ifBlank { "页面无可提取正文。" }
                        buildString {
                            append("标题：$title\n")
                            append("URL：${result.page.finalUrl}\n\n正文：\n")
                            append(body)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ToolReply.failed("web_fetch", e.message)
            }
        }
    }

    private suspend fun fetchArticlePage(url: String): FetchResult {
        val first = get(KtorAgentWebPolicy.withSogouClickParams(url), WECHAT_UA)
        if (first is FetchResult.Ok || first is FetchResult.Blocked) return first
        if (first is FetchResult.Failed && first.reason == "captcha_or_blocked") return first
        if (!KtorAgentWebPolicy.isSogouJumpUrl(url)) return first
        val second = get(KtorAgentWebPolicy.withSogouClickParams(url, extraOffset = 28), WECHAT_UA)
        return if (second is FetchResult.Ok || second is FetchResult.Blocked) second else get(url, APP_UA)
    }

    private fun renderArticle(page: Page): String {
        if (KtorAgentWebPolicy.looksLikeCaptcha(page.html)) {
            return ToolReply.failed("web_fetch", "captcha_or_blocked")
        }
        if (KtorAgentWebPolicy.looksLikeWeChatBlock(page.html)) {
            return ToolReply.failed("web_fetch", "wechat_blocked")
        }
        val title = KtorAgentWebPolicy.extractTitle(page.html).ifBlank { page.finalUrl }
        val body = KtorAgentWebPolicy.truncateMarkdown(
            KtorAgentWebPolicy.extractArticleText(page.html, page.finalUrl),
        ).ifBlank { "页面无可提取正文。" }
        return buildString {
            append("标题：$title\n")
            append("URL：${page.finalUrl}\n\n正文：\n")
            append(body)
        }
    }

    private suspend fun search(query: String, limit: Int): String = withContext(Dispatchers.IO) {
        if (query.isBlank()) return@withContext ToolReply.missing("query")
        val want = limit.coerceIn(1, MAX_RESULTS)
        val encoded = query.encodeURLParameter(spaceToPlus = true)
        try {
            requireCurrent()
            // Visit homepage once to seed isolated session cookies.
            val home = get("https://weixin.sogou.com/", SEARCH_UA)
            if (home is FetchResult.Blocked) return@withContext ToolReply.failed(TOOL_NAME, home.reason)

            val urls = listOf(
                "https://weixin.sogou.com/weixin?type=2&ie=utf8&s_from=input&query=$encoded",
                "https://weixin.sogou.com/weixinwap?type=2&query=$encoded",
            )
            var rows: List<SearchRow> = emptyList()
            for (url in urls) {
                val res = get(url, SEARCH_UA)
                when (res) {
                    is FetchResult.Blocked -> return@withContext ToolReply.failed(TOOL_NAME, res.reason)
                    is FetchResult.Ok -> {
                        if (KtorAgentWebPolicy.looksLikeCaptcha(res.page.html)) {
                            return@withContext ToolReply.failed(TOOL_NAME, "captcha_or_blocked")
                        }
                        val parsed = parseResults(res.page.html, want, res.page.finalUrl)
                        if (parsed.isNotEmpty()) {
                            rows = parsed
                            break
                        }
                    }
                    is FetchResult.Failed -> Unit
                }
            }
            if (rows.isEmpty()) return@withContext ToolReply.empty("query: $query")
            buildString {
                append("「$query」｜搜狗微信｜${rows.size} 条\n")
                rows.forEachIndexed { i, row ->
                    append("[${i + 1}] ${row.title}｜${row.link}")
                    if (row.snippet.isNotBlank()) append("｜${row.snippet.take(240)}")
                    append("\n")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolReply.failed(TOOL_NAME, e.message)
        }
    }

    internal data class SearchRow(val title: String, val link: String, val snippet: String)

    private class Page(val finalUrl: String, val html: String)

    private sealed interface FetchResult {
        class Ok(val page: Page) : FetchResult
        class Blocked(val reason: String) : FetchResult
        class Failed(val reason: String) : FetchResult
    }

    private suspend fun get(initialUrl: String, userAgent: String): FetchResult {
        var currentUrl = initialUrl
        for (hop in 0..KtorAgentWebPolicy.MAX_REDIRECTS) {
            requireCurrent()
            val target = resolvePublicHop(currentUrl) ?: return FetchResult.Blocked(KtorAgentWebPolicy.BLOCKED_MESSAGE)
            when (val outcome = executeGetHop(currentUrl, target, userAgent, hop)) {
                is Step.Redirect -> currentUrl = outcome.nextUrl
                is Step.Done -> return outcome.result
            }
        }
        return FetchResult.Failed("too_many_redirects")
    }

    private suspend fun resolvePublicHop(url: String): Url? = try {
        KtorAgentWebPolicy.requirePublicHttpUrl(url, resolveHost)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun executeGetHop(currentUrl: String, target: Url, userAgent: String, hop: Int): Step {
        val cookies = cookieStorage.get(target)
        return client.prepareGet(target) {
            header(HttpHeaders.UserAgent, userAgent)
            header(HttpHeaders.Accept, "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            header(HttpHeaders.AcceptLanguage, "zh-CN,zh;q=0.9,en;q=0.6")
            header(HttpHeaders.Referrer, "https://weixin.sogou.com/")
            if (cookies.isNotEmpty()) {
                header(HttpHeaders.Cookie, cookies.joinToString("; ") { renderCookieHeader(it) })
            }
        }.execute { resp -> readGetStep(resp, currentUrl, target, hop) }
    }

    private suspend fun readGetStep(
        resp: io.ktor.client.statement.HttpResponse,
        currentUrl: String,
        target: Url,
        hop: Int,
    ): Step {
        requireCurrent()
        storeCookies(target, resp.setCookie())
        val status = resp.status.value
        if (KtorAgentWebPolicy.isRedirectStatus(status)) {
            if (hop == KtorAgentWebPolicy.MAX_REDIRECTS) {
                return Step.Done(FetchResult.Failed("too_many_redirects"))
            }
            val location = resp.headers[HttpHeaders.Location].orEmpty()
            val nextUrl = KtorAgentWebPolicy.resolveHttpUrl(currentUrl, location)
                ?: return Step.Done(FetchResult.Blocked(KtorAgentWebPolicy.BLOCKED_MESSAGE))
            return Step.Redirect(nextUrl)
        }
        if (!resp.status.isSuccess()) return Step.Done(FetchResult.Failed("http_$status"))
        if (KtorAgentWebPolicy.isBinaryContentType(resp.headers[HttpHeaders.ContentType])) {
            return Step.Done(FetchResult.Failed("binary_content"))
        }
        val bytes = resp.bodyAsChannel().readRemaining(KtorAgentWebPolicy.HTML_READ_BYTES).readByteArray()
        requireCurrent()
        return if (bytes.isEmpty()) Step.Done(FetchResult.Failed("empty_body"))
        else Step.Done(FetchResult.Ok(Page(currentUrl, bytes.decodeToString())))
    }

    private sealed interface Step {
        class Redirect(val nextUrl: String) : Step
        class Done(val result: FetchResult) : Step
    }

    private suspend fun storeCookies(requestUrl: Url, setCookies: List<Cookie>) {
        val host = requestUrl.host.lowercase().trimEnd('.')
        for (rawCookie in setCookies) {
            if (rawCookie.name.isBlank() || rawCookie.value.length > MAX_COOKIE_VALUE_LENGTH) continue
            if (!isCookieDomainAllowed(host, rawCookie.domain)) continue
            val defaultPath = requestUrl.encodedPath.substringBeforeLast('/').ifEmpty { "/" }
            val normalizedCookie = rawCookie.copy(
                domain = rawCookie.domain?.takeIf { it.isNotBlank() } ?: requestUrl.host,
                path = rawCookie.path?.takeIf { it.startsWith('/') } ?: defaultPath,
            )
            cookieStorage.addCookie(requestUrl, normalizedCookie)
        }
    }

    private fun isCookieDomainAllowed(requestHost: String, cookieDomain: String?): Boolean {
        val domain = cookieDomain?.trim()?.trimStart('.')?.trimEnd('.')?.lowercase().orEmpty()
        if (domain.isEmpty()) return true
        if ('.' !in domain) return false
        return requestHost == domain || requestHost.endsWith(".$domain")
    }

    private fun requireCurrent() {
        if (!current()) throw CancellationException("账号已切换")
    }

    companion object {
        const val TOOL_NAME = "wechat_search"
        const val MAX_RESULTS = 20
        private const val MAX_COOKIE_VALUE_LENGTH = 4_096

        private const val SEARCH_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val WECHAT_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 MicroMessenger/8.0.50.2701(0x2800323B) NetType/WIFI Language/zh_CN"

        private val defaultClient by lazy {
            HttpClient(toolboxEngine()) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 6_000
                    socketTimeoutMillis = 10_000
                    requestTimeoutMillis = 15_000
                }
            }
        }

        /** Parse Sogou WeChat result items (`ul.news-list > li` or `li[id^=sogou_vr_]`). */
        internal fun parseResults(html: String, limit: Int, baseUrl: String): List<SearchRow> {
            val doc = HtmlDom.parseDocument(html)
            return doc.elements()
                .filter(::isSogouResultItem)
                .mapNotNull { item ->
                    val linkEl = findTitleLink(item) ?: return@mapNotNull null
                    val title = linkEl.text().collapseWhitespace().ifBlank { return@mapNotNull null }
                    val rawHref = linkEl.attr("href").trim()
                    val link = KtorAgentWebPolicy.resolveHttpUrl(baseUrl, rawHref) ?: return@mapNotNull null
                    if (!KtorAgentWebPolicy.isPublicHttpUrl(link)) return@mapNotNull null
                    val snippet = item.elements()
                        .firstOrNull { it.hasClass("txt-info") || it.hasClass("s-p") }
                        ?.text()?.collapseWhitespace().orEmpty()
                    SearchRow(title, link, snippet)
                }
                .distinctBy { it.link }
                .take(limit)
                .toList()
        }

        private fun isSogouResultItem(el: HtmlElement): Boolean {
            if (el.tag != "li") return false
            val parent = el.parent
            if (parent != null && parent.tag == "ul" && parent.hasClass("news-list")) return true
            return el.attr("id").startsWith("sogou_vr_")
        }

        private fun findTitleLink(item: HtmlElement): HtmlElement? {
            // Try selectors in priority order so thumbnail links never preempt the article title link.
            val elements = item.elements().toList()
            elements.firstOrNull { el ->
                el.tag == "a" && hasAncestorWithin(el, item) { it.tag == "h3" }?.let { h3 ->
                    hasAncestorWithin(h3, item) { it.hasClass("txt-box") } != null
                } == true
            }?.let { return it }
            elements.firstOrNull { el ->
                el.tag == "a" && hasAncestorWithin(el, item) { it.tag == "h3" } != null
            }?.let { return it }
            return elements.firstOrNull { el -> el.tag == "a" && el.attr("target") == "_blank" }
        }

        private fun hasAncestorWithin(start: HtmlElement, boundary: HtmlElement, match: (HtmlElement) -> Boolean): HtmlElement? {
            var cursor = start.parent
            while (cursor != null) {
                if (match(cursor)) return cursor
                if (cursor === boundary) return null
                cursor = cursor.parent
            }
            return null
        }
    }
}
