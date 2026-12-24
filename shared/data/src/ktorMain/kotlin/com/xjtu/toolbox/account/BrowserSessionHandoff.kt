package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isCasOrigin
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
    }
}

internal enum class BrowserLoginScope(val forceGateway: Boolean = false) {
    TARGET_ONLY, SCHOOL_LINK, DIRECTORY_TAP, VENUE_ORDER(forceGateway = true), LMS_WEB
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

