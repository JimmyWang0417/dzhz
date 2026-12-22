package com.xjtu.toolbox.auth

import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsProfileApi
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** Activity registration and student records share the SS session but select different roles. */
internal class SsOrigins(vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        return when (url.host.lowercase()) {
            CampusOAuth.HOST -> CampusOAuth.isAuthorization(url.encodedPath)
            SsLogin.HOST -> url.encodedPath in indexes || url.encodedPath.startsWith(callbackRoot) ||
                canPostSite(url) || acceptsCover(url)
            else -> false
        }
    }

    override fun canPostSite(url: Url): Boolean {
        if (url.host != SsLogin.HOST) return false
        val target = url.toString()
        return when {
            target in forms -> true
            target.startsWith("${SsProfileApi.CONFIG}?appId=") -> {
                val id = url.parameters["appId"] ?: return false
                id.isNotEmpty() && id.all { it in '0'..'9' } &&
                    target == "${SsProfileApi.CONFIG}?appId=$id&appName=${SsProfileApi.APP}"
            }
            target.startsWith("${SsProfileApi.CHANGE_ROLE}/") && target.endsWith(".do") ->
                SsProfileApi.ROLE_ID.matches(target.substringAfterLast('/').removeSuffix(".do")) &&
                    target.substringBeforeLast('/') == SsProfileApi.CHANGE_ROLE
            else -> false
        }
    }

    // SsLogin uses the CAS transport for these forms. Never forward a role form on a 307/308.
    override fun redirectHeaders(source: Url, wireSource: Url, headers: Headers): Headers {
        if (source.toString() in loginForms) throw CasOriginRejected()
        return super.redirectHeaders(source, wireSource, headers)
    }

    override fun header(name: String, value: String): String? = when {
        name.equals(HttpHeaders.Referrer, true) -> super.header(name, value)
        name.equals(HttpHeaders.Accept, true) -> value
        CasRequest.isAjaxHeader(name, value) -> value
        else -> null
    }

    companion object {
        private const val callbackRoot = "/xsfw/sys/pubauthapp/"
        private val coverPath = Url(SsActivityApi.COVER_URL).encodedPath
        private val indexes = setOf(Url(SsLogin.APP_INDEX).encodedPath, Url(SsProfileApi.INDEX).encodedPath)
        private val loginForms = setOf(SsLogin.ROLE_CONFIG, SsLogin.MENU_INFO)
        private val forms = buildSet {
            addAll(loginForms)
            SsActivityEndpoint.entries.forEach { add(it.url) }
            add(SsProfileApi.COMMON_ROLE)
            add("${SsProfileApi.BASE}/${SsProfileApi.FIELD_SET}")
            for (part in SsProfileApi.Part.entries) {
                add("${SsProfileApi.BASE}/${part.module}")
                add("${SsProfileApi.BASE}/${SsProfileApi.dataPath(part)}")
            }
        }
        private val image = Regex("""/(?:[a-z0-9_~-]+/)*[a-z0-9_~.-]+\.(?:jpe?g|png|gif|webp|avif)""", RegexOption.IGNORE_CASE)

        /** A cover URL comes from the server. It cannot select another API or a login hop. */
        fun acceptsCover(url: Url): Boolean {
            if (!url.isCasOrigin() || url.host != SsLogin.HOST || url.fragment.isNotEmpty()) return false
            if (url.encodedPath.startsWith(callbackRoot)) return false
            if (image.matches(url.encodedPath)) return true
            if (url.encodedPath != coverPath) return false
            return url.parameters.names() == setOf("fileToken", "type") &&
                !url.parameters.getAll("fileToken")?.singleOrNull().isNullOrBlank() &&
                url.parameters.getAll("type") == listOf("3")
        }
    }
}
