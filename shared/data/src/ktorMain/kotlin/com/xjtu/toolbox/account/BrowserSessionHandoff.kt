package com.xjtu.toolbox.account

import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.auth.schoolBrowserCookies
import com.xjtu.toolbox.auth.venueBrowserCookies

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isCasOrigin
import com.xjtu.toolbox.auth.isSchoolCookieHost
import com.xjtu.toolbox.auth.officialLoginCookie
import com.xjtu.toolbox.browser.keepOutOfWebView
import com.xjtu.toolbox.plugin.DOMAIN_PATTERN
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/** 单次导航对应唯一精确目标地址；Cookie 选择与账号核对由数据源自身负责。 */
internal class BrowserSessionHandoff(
    private val destination: String,
    private val current: () -> Boolean,
    private val read: suspend () -> List<BrowserCookieInstall>,
) {
    private val consumed = MutableStateFlow(false)

    fun validFor(url: String) = url == destination && current()

    suspend fun consume(url: String): List<BrowserCookieInstall> {
        if (!consumed.compareAndSet(false, true) || !validFor(url)) return emptyList()
        return try {
            read().takeIf { validFor(url) }.orEmpty()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            emptyList()
        }
    }
}

// 不生成 toString：目标地址与 Cookie 值均可能包含会话凭据。
internal class BrowserCookieInstall private constructor(val url: String, val line: String) {
    companion object {
        fun forIssuer(url: String, line: String): BrowserCookieInstall? {
            val issuer = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return null
            if (officialLoginCookie(issuer.host.lowercase()) != line.substringBefore('=')) return null
            return BrowserCookieInstall(url, line)
        }

        /**
         * 校验插件直连站点的序列化 Cookie：
         * 仅允许匹配 [allowedHosts]（含可选子域）的 HTTPS `*.xjtu.edu.cn:443` 目标，
         * 禁止导出 `login.xjtu.edu.cn` / `cas.xjtu.edu.cn` 与 `TGC`，并校验 Cookie 属性安全性。
         */
        fun forPluginSite(
            url: String,
            line: String,
            allowedHosts: Set<String>,
            allowSubdomains: Boolean = true,
        ): BrowserCookieInstall? {
            val target = validatedBrowserTarget(url) ?: return null
            val host = target.host.lowercase()
            if (host == "login.xjtu.edu.cn" || host == "cas.xjtu.edu.cn") return null
            val allowed = allowedHosts
                .map { it.trim().lowercase().removePrefix(".").removeSuffix(".") }
                .filter { it.isNotEmpty() }
                .toSet()
            if (!hostMatches(host, allowed, allowSubdomains)) return null
            return validatedCookieInstall(
                url = url,
                line = line,
                host = host,
                isAllowedDomain = { cleaned ->
                    cleaned.length <= 253 &&
                        DOMAIN_PATTERN.matches(cleaned) &&
                        isSchoolCookieHost(cleaned) &&
                        cleaned != "login.xjtu.edu.cn" &&
                        cleaned != "cas.xjtu.edu.cn" &&
                        hostMatches(cleaned, allowed, allowSubdomains)
                },
                validateHostAndCookie = { name, domainAttr, _ ->
                    name != "TGC" && !keepOutOfWebView(name, domainAttr, host)
                },
            )
        }

        private fun hostMatches(host: String, allowed: Set<String>, allowSubdomains: Boolean): Boolean =
            host in allowed || (allowSubdomains && allowed.any { host.endsWith(".$it") })

        private class CookieAttrState(
            var hasDomain: Boolean = false,
            var domainAttr: String? = null,
            var hasPath: Boolean = false,
            var secure: Boolean = false,
            var sameSiteNone: Boolean = false,
        )

        private fun validatedCookieInstall(
            url: String,
            line: String,
            host: String,
            isAllowedDomain: (String) -> Boolean,
            validateHostAndCookie: (name: String, domainAttr: String?, secure: Boolean) -> Boolean,
        ): BrowserCookieInstall? {
            if (line.isEmpty() || line.any { it == '\r' || it == '\n' || it.isISOControl() }) return null
            val parts = line.split(';')
            val nameValue = parseNameValue(parts.first().trim()) ?: return null
            val state = CookieAttrState()
            for (rawPart in parts.drop(1)) {
                if (!applyCookieAttribute(rawPart, host, state, isAllowedDomain)) return null
            }
            if (state.sameSiteNone && !state.secure) return null
            if (!validateHostAndCookie(nameValue.first, state.domainAttr, state.secure)) return null
            return BrowserCookieInstall(url, line)
        }

        private fun parseNameValue(part: String): Pair<String, String>? {
            val eq = part.indexOf('=')
            if (eq <= 0) return null
            val name = part.substring(0, eq)
            val value = part.substring(eq + 1)
            val validName = name.length in 1..256 && name.all { it in '!'..'~' && it !in "()<>@,;:\\\"/[]?={}" }
            val validValue = value.length in 1..4096 && value.all { it in '!'..'~' && it !in ";,\\\"" }
            return if (validName && validValue) name to value else null
        }

        private fun applyCookieAttribute(
            rawPart: String,
            host: String,
            state: CookieAttrState,
            isAllowedDomain: (String) -> Boolean,
        ): Boolean {
            val part = rawPart.trim()
            if (part.isEmpty()) return true
            val attrEq = part.indexOf('=')
            val attrName = (if (attrEq >= 0) part.substring(0, attrEq) else part).trim().lowercase()
            val attrVal = if (attrEq >= 0) part.substring(attrEq + 1).trim() else ""
            return when (attrName) {
                "domain" -> applyDomainAttr(attrVal, host, state, isAllowedDomain)
                "path" -> applyPathAttr(attrVal, state)
                "secure" -> if (attrEq >= 0) false else { state.secure = true; true }
                "httponly" -> attrEq < 0
                "samesite" -> applySameSiteAttr(attrVal, state)
                "max-age", "expires" -> isValidExpiryOrAgeAttr(attrName, attrVal)
                else -> false
            }
        }

        private fun applyDomainAttr(
            attrVal: String,
            host: String,
            state: CookieAttrState,
            isAllowedDomain: (String) -> Boolean,
        ): Boolean {
            if (state.hasDomain) return false
            state.hasDomain = true
            val cleaned = attrVal.removePrefix(".").lowercase()
            if (!isAllowedDomain(cleaned) || host != cleaned && !host.endsWith(".$cleaned")) return false
            state.domainAttr = cleaned
            return true
        }

        private fun applyPathAttr(attrVal: String, state: CookieAttrState): Boolean {
            if (state.hasPath) return false
            state.hasPath = true
            return attrVal.startsWith('/') &&
                attrVal.length <= 1024 &&
                attrVal.all { it in '!'..'~' && it !in ";,\\\"" }
        }

        private fun applySameSiteAttr(attrVal: String, state: CookieAttrState): Boolean = when (attrVal.lowercase()) {
            "strict", "lax" -> true
            "none" -> {
                state.sameSiteNone = true
                true
            }
            else -> false
        }

        private fun isValidExpiryOrAgeAttr(attrName: String, attrVal: String): Boolean =
            if (attrName == "max-age") (attrVal.toLongOrNull() ?: 0L) > 0L else attrVal.isNotEmpty()
    }
}

internal enum class BrowserLoginScope(val forceGateway: Boolean = false) {
    TARGET_ONLY, SCHOOL_LINK, DIRECTORY_TAP, VENUE_ORDER(forceGateway = true), FACE_CHECK_IN
}

internal suspend fun CampusSession.browserCookieInstalls(
    destination: String,
    scope: BrowserLoginScope,
): List<BrowserCookieInstall> {
    val target = validatedBrowserTarget(destination) ?: return emptyList()
    return when {
        scope == BrowserLoginScope.FACE_CHECK_IN ->
            if (target.host == AttendanceLogin.UNDERGRAD_HOST) faceCheckInCookieInstalls() else emptyList()
        scope == BrowserLoginScope.SCHOOL_LINK && target.host == WebVpnUrl.INSTITUTION ->
            schoolCookieInstalls(destination)
        scope == BrowserLoginScope.VENUE_ORDER ->
            venueBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(destination, it) }
        scope == BrowserLoginScope.DIRECTORY_TAP ->
            directoryCookieInstalls(destination, target)
        else ->
            standardCookieInstalls(destination, target, scope)
    }
}

/** 人脸签到 WebView 仅接收认证站自身的 host-only TGC，绝不导出业务站 Cookie 或 PC 业务令牌。 */
internal suspend fun CampusSession.faceCheckInCookieInstalls(): List<BrowserCookieInstall> =
    listOf(XJTULogin.CAS_HOST, "cas.xjtu.edu.cn").flatMap { host ->
        val page = "https://$host/cas/login"
        officialBrowserCookies(page).mapNotNull { line ->
            if (!line.startsWith("TGC=") || line.split(';').drop(1).any {
                    it.trim().substringBefore('=').trim().equals("domain", ignoreCase = true)
                }
            ) null
            else BrowserCookieInstall.forIssuer(page, line)
        }
    }

private fun validatedBrowserTarget(destination: String): Url? {
    if (!destination.startsWith("https://")) return null
    if (destination.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
    val target = casUrlOrNull(destination)?.takeIf { it.isCasOrigin() } ?: return null
    val authority = destination.drop(8).takeWhile { it !in "/?#" }.lowercase()
    return target.takeIf { authority == it.host || authority == "${it.host}:443" }
}

private suspend fun CampusSession.schoolCookieInstalls(destination: String): List<BrowserCookieInstall> {
    val issuer = destination.substringBefore('#')
    return schoolBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(issuer, it) }
}

private suspend fun CampusSession.directoryCookieInstalls(
    destination: String,
    target: Url,
): List<BrowserCookieInstall> {
    try {
        prepareBrowserSso()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // 统一认证刷新失败不会使独立的网关登录态失效。
        return officialBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(destination, it) }
    }
    return standardCookieInstalls(destination, target, BrowserLoginScope.DIRECTORY_TAP)
}

private suspend fun CampusSession.standardCookieInstalls(
    destination: String,
    target: Url,
    scope: BrowserLoginScope,
): List<BrowserCookieInstall> {
    val pages = mutableListOf(destination)
    if (scope != BrowserLoginScope.TARGET_ONLY) {
        // 认证服务只接收其自身域名的票据，绝不把票据附着到业务页面地址。
        for (host in listOf(XJTULogin.CAS_HOST, "cas.xjtu.edu.cn")) {
            if (host != target.host) pages += "https://$host/cas/login"
        }
    }
    return pages.flatMap { page ->
        officialBrowserCookies(page).mapNotNull { line -> BrowserCookieInstall.forIssuer(page, line) }
    }
}
