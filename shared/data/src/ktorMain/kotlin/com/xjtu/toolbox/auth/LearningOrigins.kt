package com.xjtu.toolbox.auth

import com.xjtu.toolbox.dzpz.TranscriptApiCore
import com.xjtu.toolbox.lms.*
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.*

/** Each client has one business site, even though the gateway serves both on one host. */
internal class LearningOrigins(private val type: LoginType, private val vpn: WebVpnCodec) :
    RestrictedCasOrigins(vpn) {
    init {
        require(type == LoginType.LMS || type == LoginType.DZPZ)
    }

    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        val path = url.encodedPath
        if (type == LoginType.DZPZ) {
            return url.host == DzpzLogin.HOST && (path.isRoot() || DzpzLogin.isLoginEntry(url) ||
                path in DzpzLogin.landingPaths || path in TranscriptApiCore.readPaths || canPostSite(url))
        }
        if (url.host == identity.host) {
            return path == identity.encodedPath || url == token
        }
        if (url.host != LmsLogin.HOST) return false
        return path.isRoot() || LmsLogin.isCallback(url, strictLocale = true) ||
            url.encodedPathAndQuery == "/$LMS_TODOS_PATH" || LmsPath.isReadPath(path) || canPostSite(url)
    }

    private fun String.isRoot() = isEmpty() || this == "/"

    override fun canPostSite(url: Url): Boolean {
        val path = url.encodedPath
        if (type == LoginType.DZPZ) return url.encodedPathAndQuery in TranscriptApiCore.formPaths
        if (url.host != LmsLogin.HOST) return url == token
        return when {
            url == session || url.encodedPathAndQuery == "/$LMS_MY_COURSES_PATH" -> true
            LmsPath.READ_ORG.matches(path) -> path == url.encodedPathAndQuery
            LmsPath.READ_COURSE.matches(path) -> url.parameters.names() == setOf(LmsPath.ORG_ID) &&
                (url.parameters.getAll(LmsPath.ORG_ID)?.singleOrNull()?.toIntOrNull() ?: 0) > 0
            LmsPath.READ_NOTIFICATIONS.matches(path) -> url.parameters.names() == setOf(LmsPath.TYPES) &&
                url.parameters.getAll(LmsPath.TYPES)?.all { it.isNotBlank() } == true
            else -> false
        }
    }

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
        // Return signed media links to the anonymous attachment client. Never authorize
        // media as a destination of the authenticated gateway client.
        if (type == LoginType.LMS && source.host == LmsLogin.HOST && LmsPath.BLOB.matches(source.encodedPath) &&
            raw.none { it == '\\' || it.isISOControl() || it.isWhitespace() }) {
            val absolute = if (raw.startsWith('/') && !raw.startsWith("//")) "https://${wireSource.host}$raw" else raw
            val target = vpn.fromVpnUrl(absolute) ?: absolute
            if (target.startsWith("https://") && isLmsMediaUrl(target)) {
                return Headers.build {
                    headers.forEach { name, values ->
                        if (!name.equals(HttpHeaders.Location, true)) appendAll(name, values)
                    }
                    append(HttpHeaders.Location, target)
                }
            }
        }
        return super.redirectHeaders(source, wireSource, headers)
    }

    private companion object {
        val identity = Url(LmsLogin.AUTH_URL)
        val token = Url(LmsLogin.TOKEN_URL)
        val session = Url(LmsLogin.SESSION_URL)
    }
}
