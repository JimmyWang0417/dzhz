package com.xjtu.toolbox.faculty

import io.ktor.http.URLBuilder
import io.ktor.http.URLDecodeException
import io.ktor.http.URLParserException
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.appendPathSegments

internal object FacultyUrls {
    private const val SEARCH_DOMAIN = "faculty.xjtu.edu.cn"
    private const val HOMEPAGE_DOMAIN = "gr.xjtu.edu.cn"
    const val FACULTY_HOST = "https://$SEARCH_DOMAIN"
    const val HOMEPAGE_HOST = "https://$HOMEPAGE_DOMAIN"
    const val FILTER_PAGE_URL = "$FACULTY_HOST/search.jsp?urltype=tree.TreeTempUrl&wbtreeid=1041"

    private const val SEARCH_URL = "$FACULTY_HOST/system/resource/tsites/advancesearch.jsp"

    /** 页面模板参数，和教师检索条件无关，但服务端要求存在。 */
    private val FIXED_PARAMS = mapOf(
        "viewmode" to "8",
        "viewid" to "1095235",
        "siteOwner" to "2105667170",
        "viewUniqueId" to "1095235",
        "ispreview" to "false",
        "basenum" to "0",
        "productType" to "0",
        "ellipsis" to "...",
        "alignright" to "false",
    )
    private val invalidEscape = Regex("%(?![0-9a-fA-F]{2})")
    private val LANGS = setOf("zh_CN", "en")

    /** advancesearch.jsp 的 JSON 响应使用 text/html，按正文首字符识别。 */
    fun looksLikeJson(body: String): Boolean =
        body.trimStart().firstOrNull()?.let { it == '{' || it == '[' } == true

    fun searchUrl(query: FacultySearchQuery, page: Int, pageSize: Int, profileLength: Int, lang: String): String =
        URLBuilder(SEARCH_URL).apply {
            parameters.append("pageindex", page.toString())
            parameters.append("pagesize", pageSize.toString())
            parameters.append("showlang", lang)
            parameters.append("profilelen", profileLength.coerceAtLeast(0).toString())
            parameters.append("collegeid", query.collegeId.toString())
            parameters.append("disciplineid", query.disciplineId.toString())
            parameters.append("enrollid", query.enrollDisciplineId.toString())
            parameters.append("honorid", query.honorId.toString())
            parameters.append("teacherName", query.name.trim())
            parameters.append("searchDirection", query.researchDirection.trim())
            parameters.append("py", query.pinyin.trim())
            // 职称、导师身份由本地筛选。仍保留服务端要求的参数。
            parameters.append("rankid", "0")
            parameters.append("degreeid", "0")
            parameters.append("tutorType", "")
            FIXED_PARAMS.forEach { (key, value) -> parameters.append(key, value) }
        }.buildString()

    /** 认得的站点规整为中文主页，学院页和站外地址原样返回。 */
    fun normalizeHomepage(raw: String, unwrap: (String) -> String?): String {
        val trimmed = raw.trim()
        val plain = unwrap(trimmed) ?: trimmed
        val url = httpUrlOrNull(plain) ?: return plain
        if (url.user != null || url.password != null || url.port != url.protocol.defaultPort) return plain
        val segments = url.segments.filter { it.isNotEmpty() }
        val site = when (url.host.lowercase()) {
            HOMEPAGE_DOMAIN -> segments.dropWhile { it in LANGS || it == "web" }.firstOrNull()
            SEARCH_DOMAIN -> segments.firstOrNull()?.takeIf { segments.getOrNull(1) in LANGS }
            else -> null
        }?.takeUnless { !validSegment(it) || it.startsWith("_") || it == "system" || it.endsWith(".jsp") || it.endsWith(".htm") }
        return site?.let { siteUrl(it, "zh_CN") } ?: plain
    }

    private fun validSegment(site: String): Boolean =
        site.isNotBlank() && site != "." && site != ".." && site.none { it == '/' || it == '\\' || it.isISOControl() }

    fun siteOf(raw: String): String? = httpUrlOrNull(raw)?.let(::siteOf)

    /** 网络入口只接受主页站的标准页面和默认端口。带用户信息的 URL 作为外链返回。 */
    fun directHomepageSite(raw: String): String? {
        val url = httpUrlOrNull(raw) ?: return null
        if (url.protocol != URLProtocol.HTTPS || url.user != null || url.password != null || url.port != 443) return null
        if ('?' in raw || '#' in raw || !url.encodedPath.endsWith("/zh_CN/index.htm")) return null
        if (raw.any { it == '\\' || it <= '\u001f' || it == '\u007f' }) return null
        return siteOf(url)?.takeIf(::validSegment)
    }

    private fun siteOf(url: Url): String? {
        if (!url.host.equals(HOMEPAGE_DOMAIN, ignoreCase = true)) return null
        if (url.encodedPath.endsWith('/')) return null
        return url.segments.takeIf { it.size == 3 && it[1] in LANGS && it[2] == "index.htm" }?.first()
    }

    private fun httpUrlOrNull(raw: String): Url? {
        val value = raw.trim()
        if (invalidEscape.containsMatchIn(value)) return null
        if (!value.startsWith("https://", ignoreCase = true) && !value.startsWith("http://", ignoreCase = true)) {
            return null
        }
        return try {
            Url(value).takeIf { it.protocol == URLProtocol.HTTPS || it.protocol == URLProtocol.HTTP }
        } catch (_: URLParserException) {
            null
        } catch (_: URLDecodeException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun siteUrl(site: String, lang: String): String = URLBuilder(HOMEPAGE_HOST)
        .appendPathSegments(listOf(site, lang, "index.htm"), encodeSlash = true)
        .buildString()

    fun absoluteUrl(path: String, host: String = HOMEPAGE_HOST): String {
        val raw = when {
            path.isBlank() -> return ""
            path.startsWith("http://", true) || path.startsWith("https://", true) -> path
            path.startsWith("//") -> "https:$path"
            path.startsWith("/") -> host + path
            else -> "$host/$path"
        }
        val url = httpUrlOrNull(raw) ?: return ""
        if (url.user != null || url.password != null || url.port != url.protocol.defaultPort) return ""
        return if (url.protocol == URLProtocol.HTTP && url.host.lowercase() in setOf(SEARCH_DOMAIN, HOMEPAGE_DOMAIN)) {
            "https://" + raw.substringAfter("://").replaceFirst(Regex("^([^/?#]+):80(?=/|$)"), "$1")
        } else raw
    }
}
