package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.schoolBrowserCookies
import com.xjtu.toolbox.auth.venueBrowserCookies

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isCasOrigin
import com.xjtu.toolbox.auth.isSchoolCookieHost
import com.xjtu.toolbox.auth.isSchoolCookieSubdomain
import com.xjtu.toolbox.auth.officialLoginCookie
import com.xjtu.toolbox.browser.SCHOOL_COOKIE_HOSTS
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
         * Validates a serialized school-whitelist cookie (matching Android BrowserScreen rules):
         * HTTPS `*.xjtu.edu.cn:443` target present in normalized lowercase [allowedHosts] only,
         * no CAS `SESSION`/non-`TGC`, validated optional `Domain=` inside `xjtu.edu.cn` matching
         * target host hierarchy, safe `Path=`, `SameSite` (`Strict`/`Lax`, or `None` only with
         * `Secure`), positive `Max-Age`, and no `Partitioned`.
         */
        fun forSchoolHost(
            url: String,
            line: String,
            allowedHosts: Set<String> = SCHOOL_COOKIE_HOSTS.toSet(),
        ): BrowserCookieInstall? {
            val target = validatedBrowserTarget(url) ?: return null
            val host = target.host.lowercase()
            if (!isSchoolCookieSubdomain(host) || host !in allowedHosts) return null
            return validatedCookieInstall(
                url = url,
                line = line,
                host = host,
                isAllowedDomain = ::isSchoolCookieHost,
                validateHostAndCookie = { name, domainAttr, secure ->
                    if ((host == "login.xjtu.edu.cn" || host == "cas.xjtu.edu.cn") && name == "TGC") {
                        if (domainAttr != null || !secure) return@validatedCookieInstall false
                    }
                    !keepOutOfWebView(name, domainAttr, host)
                },
            )
        }

        /**
         * Validates a serialized cookie for a declared plugin direct-mode site:
         * HTTPS `*.xjtu.edu.cn:443` matching [allowedHosts] (optionally subdomains),
         * never allows CAS hosts (`login.xjtu.edu.cn` / `cas.xjtu.edu.cn`) or `TGC`,
         * enforces `Domain=` inside [allowedHosts] and host hierarchy, and reuses the
         * strict attribute rules from [forSchoolHost].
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

        private fun validatedCookieInstall(
            url: String,
            line: String,
            host: String,
            isAllowedDomain: (String) -> Boolean,
            validateHostAndCookie: (name: String, domainAttr: String?, secure: Boolean) -> Boolean,
        ): BrowserCookieInstall? {
            if (line.isEmpty() || line.any { it == '\r' || it == '\n' || it.isISOControl() }) return null

            val parts = line.split(';')
            val pair = parts.firstOrNull() ?: return null
            val eq = pair.indexOf('=')
            if (eq <= 0 || eq == pair.lastIndex) return null
            val name = pair.substring(0, eq)
            val value = pair.substring(eq + 1)
            if (!isCookieToken(name) || !isCookieValue(value)) return null

            var domainAttr: String? = null
            var hasDomain = false
            var hasPath = false
            var hasSameSite = false
            var hasExpires = false
            var hasMaxAge = false
            var secure = false
            var sameSiteNone = false

            for (rawAttr in parts.drop(1)) {
                val attr = rawAttr.trim()
                if (attr.isEmpty()) return null
                val sep = attr.indexOf('=')
                if (sep < 0) {
                    when (attr.lowercase()) {
                        "secure" -> secure = true
                        "httponly" -> Unit
                        else -> return null
                    }
                } else {
                    val key = attr.substring(0, sep).trim().lowercase()
                    val attrVal = attr.substring(sep + 1).trim()
                    when (key) {
                        "domain" -> {
                            if (hasDomain) return null
                            hasDomain = true
                            val cleaned = attrVal.removePrefix(".").lowercase()
                            if (!isAllowedDomain(cleaned) || (host != cleaned && !host.endsWith(".$cleaned"))) {
                                return null
                            }
                            domainAttr = cleaned
                        }
                        "path" -> {
                            if (hasPath) return null
                            hasPath = true
                            if (!attrVal.startsWith('/') || attrVal.length > 1024 ||
                                attrVal.any { it !in '!'..'~' || it in ";,\\\"" }
                            ) return null
                        }
                        "max-age" -> {
                            if (hasMaxAge) return null
                            hasMaxAge = true
                            val seconds = attrVal.toLongOrNull() ?: return null
                            if (seconds <= 0L) return null
                        }
                        "expires" -> {
                            if (hasExpires) return null
                            hasExpires = true
                            if (!HTTP_DATE.matches(attrVal)) return null
                        }
                        "samesite" -> {
                            if (hasSameSite) return null
                            hasSameSite = true
                            when (attrVal.lowercase()) {
                                "strict", "lax" -> Unit
                                "none" -> sameSiteNone = true
                                else -> return null
                            }
                        }
                        else -> return null
                    }
                }
            }
            if (sameSiteNone && !secure) return null
            if (!validateHostAndCookie(name, domainAttr, secure)) return null
            return BrowserCookieInstall(url, line)
        }

        private val HTTP_DATE = Regex("[A-Z][a-z]{2}, [0-9]{2} [A-Z][a-z]{2} [0-9]{4} [0-9]{2}:[0-9]{2}:[0-9]{2} GMT")
        private val ESCAPED_CONTROL = Regex("%(?:[01][0-9a-f]|7f)", RegexOption.IGNORE_CASE)
        private fun isCookieToken(name: String): Boolean =
            name.length in 1..256 && name.all { it in '!'..'~' && it !in "()<>@,;:\\\"/[]?={}" }
        private fun isCookieValue(value: String): Boolean =
            value.length in 1..4096 && value.all { it in '!'..'~' && it !in ";,\\\"" } &&
                !ESCAPED_CONTROL.containsMatchIn(value)
    }
}

internal enum class BrowserLoginScope(val forceGateway: Boolean = false) {
    TARGET_ONLY, SCHOOL_LINK, DIRECTORY_TAP, VENUE_ORDER(forceGateway = true), LMS_WEB, SCHOOL_WHITELIST
}

internal suspend fun CampusSession.browserCookieInstalls(
    destination: String,
    scope: BrowserLoginScope,
): List<BrowserCookieInstall> {
    val target = validatedBrowserTarget(destination) ?: return emptyList()
    return when {
        scope == BrowserLoginScope.SCHOOL_LINK && target.host.equals(WebVpnUrl.INSTITUTION, ignoreCase = true) ->
            schoolCookieInstalls(destination)
        scope == BrowserLoginScope.VENUE_ORDER ->
            venueBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(destination, it) }
        scope == BrowserLoginScope.LMS_WEB ->
            lmsBrowserCookies(destination)
        scope == BrowserLoginScope.SCHOOL_WHITELIST ->
            schoolWhitelistBrowserCookies(destination)
        scope == BrowserLoginScope.DIRECTORY_TAP ->
            directoryCookieInstalls(destination, target)
        else ->
            standardCookieInstalls(destination, target, scope)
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
