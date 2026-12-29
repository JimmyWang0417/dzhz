package com.xjtu.toolbox.auth

import com.xjtu.toolbox.dzpz.TranscriptApiCore
import com.xjtu.toolbox.lms.LMS_MY_COURSES_PATH
import com.xjtu.toolbox.lms.LMS_TODOS_PATH
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.lms.LmsPath
import com.xjtu.toolbox.lms.isLmsMediaUrl
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 即使经由同一网关主机，思源学堂与电子凭证仍各自维护独立的站点白名单。 */
internal class LearningOrigins(private val type: LoginType, private val vpn: WebVpnCodec) :
    RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.LMS || type == LoginType.DZPZ)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        return if (type == LoginType.DZPZ) acceptsDzpz(url) else acceptsLms(url)
    }

    private fun acceptsDzpz(url: Url): Boolean {
        val path = url.encodedPath
        return url.host == DzpzLogin.HOST && (
            path.isRoot() ||
                DzpzLogin.isLoginEntry(url) ||
                path in DzpzLogin.landingPaths ||
                path in TranscriptApiCore.readPaths ||
                canPostSite(url)
            )
    }

    private fun acceptsLms(url: Url): Boolean {
        val path = url.encodedPath
        if (url.host == identity.host) return path == identity.encodedPath || url == token
        if (url.host != LmsLogin.HOST) return false
        return path.isRoot() ||
            LmsLogin.isCallback(url, strictLocale = true) ||
            url.encodedPathAndQuery == "/$LMS_TODOS_PATH" ||
            LmsPath.isReadPath(path) ||
            canPostSite(url)
    }

    private fun String.isRoot() = isEmpty() || this == "/"

    override fun canPostSite(url: Url): Boolean {
        if (type == LoginType.DZPZ) return url.encodedPathAndQuery in TranscriptApiCore.formPaths
        if (url.host != LmsLogin.HOST) return url == token
        return canPostLmsPath(url)
    }

    private fun canPostLmsPath(url: Url): Boolean {
        val path = url.encodedPath
        return when {
            url == session || url.encodedPathAndQuery == "/$LMS_MY_COURSES_PATH" -> true
            LmsPath.ANSWER_NUMBER_ROLLCALL.matches(path) -> path == url.encodedPathAndQuery
            LmsPath.READ_ORG.matches(path) -> path == url.encodedPathAndQuery
            LmsPath.READ_COURSE.matches(path) -> hasPositiveOrgId(url)
            LmsPath.READ_NOTIFICATIONS.matches(path) -> hasValidNotificationTypes(url)
            else -> false
        }
    }

    private fun hasPositiveOrgId(url: Url): Boolean =
        url.parameters.names() == setOf(LmsPath.ORG_ID) &&
            (url.parameters.getAll(LmsPath.ORG_ID)?.singleOrNull()?.toIntOrNull() ?: 0) > 0

    private fun hasValidNotificationTypes(url: Url): Boolean =
        url.parameters.names() == setOf(LmsPath.TYPES) &&
            url.parameters.getAll(LmsPath.TYPES)?.all { it.isNotBlank() } == true

    override fun header(name: String, value: String): String? = when {
        name.equals(HttpHeaders.Referrer, true) -> super.header(name, value)
        name.equals(HttpHeaders.Accept, true) -> value
        CasRequest.isAjaxHeader(name, value) -> value
        else -> null
    }

    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        val raw = headers.getAll(HttpHeaders.Location)?.singleOrNull()
            ?: return super.redirectHeaders(source, wireSource, headers)
        if (source == token || source == session) throw CasOriginRejected()
        // 仅将签名后的媒体链接原样交还匿名附件客户端，绝不给认证网关客户端授权 media 域。
        val mediaTarget = extractLmsMediaTarget(source, wireSource, raw)
        if (mediaTarget != null) return replaceLocationHeader(headers, mediaTarget)
        return super.redirectHeaders(source, wireSource, headers)
    }

    private fun extractLmsMediaTarget(source: Url, wireSource: Url, raw: String): String? {
        if (type != LoginType.LMS || source.host != LmsLogin.HOST) return null
        if (!LmsPath.BLOB.matches(source.encodedPath)) return null
        if (raw.any { it == '\\' || it.isISOControl() || it.isWhitespace() }) return null
        val absolute = if (raw.startsWith('/') && !raw.startsWith("//")) "https://${wireSource.host}$raw" else raw
        val target = vpn.fromVpnUrl(absolute) ?: absolute
        return target.takeIf { it.startsWith("https://") && isLmsMediaUrl(it) }
    }

    private fun replaceLocationHeader(headers: Headers, target: String): Headers = Headers.build {
        headers.forEach { name, values ->
            if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
        }
        append(HttpHeaders.Location, target)
    }

    private companion object {
        val identity = Url(LmsLogin.AUTH_URL)
        val token = Url(LmsLogin.TOKEN_URL)
        val session = Url(LmsLogin.SESSION_URL)
    }
}
