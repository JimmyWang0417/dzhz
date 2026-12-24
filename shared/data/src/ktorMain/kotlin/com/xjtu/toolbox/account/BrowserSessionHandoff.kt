package com.xjtu.toolbox.account

import com.xjtu.toolbox.auth.schoolBrowserCookies
import com.xjtu.toolbox.auth.venueBrowserCookies

import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.auth.casUrlOrNull
import com.xjtu.toolbox.auth.isCasOrigin
import com.xjtu.toolbox.auth.officialLoginCookie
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
    }
}

internal enum class BrowserLoginScope(val forceGateway: Boolean = false) {
    TARGET_ONLY, SCHOOL_LINK, DIRECTORY_TAP, VENUE_ORDER(forceGateway = true)
}

internal suspend fun CampusSession.browserCookieInstalls(
    destination: String,
    scope: BrowserLoginScope,
): List<BrowserCookieInstall> {
    val target = validatedBrowserTarget(destination) ?: return emptyList()
    return when {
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
