package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isCasOrigin
import com.xjtu.toolbox.auth.SCHOOL_COOKIE_HOSTS
import com.xjtu.toolbox.auth.isSchoolCookieHost
import com.xjtu.toolbox.auth.isSchoolCookieSubdomain
import com.xjtu.toolbox.auth.keepOutOfWebView
import com.xjtu.toolbox.auth.officialLoginCookie
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow

/** One navigation, one exact destination. The source owns cookie selection and account checks. */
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

// No generated toString: both the destination and the value may contain session material.
internal class BrowserCookieInstall private constructor(val url: String, val line: String) {
    companion object {
        fun forIssuer(url: String, line: String): BrowserCookieInstall? {
            val issuer = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return null
            if (officialLoginCookie(issuer.host.lowercase()) != line.substringBefore('=')) return null
            return BrowserCookieInstall(url, line)
        }

        /**
         * Validates a serialized school-whitelist cookie (matching Android BrowserScreen rules):
         * HTTPS `*.xjtu.edu.cn:443` target only, no CAS `SESSION`/non-`TGC`, validated optional
         * `Domain=` inside `xjtu.edu.cn` matching target host hierarchy, safe `Path=`, `SameSite`
         * (`Strict`/`Lax`, or `None` only with `Secure`), positive `Max-Age`, and no `Partitioned`.
         */
        fun forSchoolHost(url: String, line: String): BrowserCookieInstall? {
            if (!url.startsWith("https://") || url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) {
                return null
            }
            val target = casUrlOrNull(url)?.takeIf { it.isCasOrigin() } ?: return null
            val host = target.host.lowercase()
            val authority = url.drop(8).takeWhile { it !in "/?#" }.lowercase()
            if ((authority != host && authority != "$host:443") || !isSchoolCookieSubdomain(host)) return null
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
                            if (!isSchoolCookieHost(cleaned) || (host != cleaned && !host.endsWith(".$cleaned"))) {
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
            if ((host == "login.xjtu.edu.cn" || host == "cas.xjtu.edu.cn") && name == "TGC") {
                if (domainAttr != null || !secure) return null
            }
            if (keepOutOfWebView(name, domainAttr, host)) return null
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
    if (!destination.startsWith("https://") || destination.any { it.isWhitespace() || it.isISOControl() || it == '\\' })
        return emptyList()
    val target = casUrlOrNull(destination)?.takeIf { it.isCasOrigin() } ?: return emptyList()
    val host = target.host.lowercase()
    val authority = destination.drop(8).takeWhile { it !in "/?#" }.lowercase()
    if (authority != host && authority != "$host:443") return emptyList()

    if (scope == BrowserLoginScope.SCHOOL_LINK && host == com.xjtu.toolbox.webvpn.WebVpnUrl.INSTITUTION) {
        val issuer = destination.substringBefore('#')
        return schoolBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(issuer, it) }
    }
    if (scope == BrowserLoginScope.VENUE_ORDER) {
        return venueBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(destination, it) }
    }
    if (scope == BrowserLoginScope.LMS_WEB) {
        return lmsBrowserCookies(destination)
    }
    if (scope == BrowserLoginScope.SCHOOL_WHITELIST) {
        return schoolWhitelistBrowserCookies(destination)
    }
    if (scope == BrowserLoginScope.DIRECTORY_TAP) {
        try {
            prepareBrowserSso()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Failure to refresh CAS does not invalidate a separate gateway login.
            return officialBrowserCookies(destination).mapNotNull { BrowserCookieInstall.forIssuer(destination, it) }
        }
    }
    val pages = mutableListOf(destination)
    if (scope != BrowserLoginScope.TARGET_ONLY) {
        // The authentication service receives its own host-only ticket, never the business page.
        for (host in listOf(XJTULogin.CAS_HOST, "cas.xjtu.edu.cn")) {
            if (host != target.host) pages += "https://$host/cas/login"
        }
    }
    return pages.flatMap { page ->
        officialBrowserCookies(page).mapNotNull { line -> BrowserCookieInstall.forIssuer(page, line) }
    }
}

