package com.xjtu.toolbox.campus

import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.browserCookieInstalls
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.VenueBrowserLinks
import com.xjtu.toolbox.browser.browserCarriesCampusSession
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.parseUrl
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 要装进网页 Cookie 存储的一条。[setCookie] 是响应头 `Set-Cookie` 的写法，[url] 是签发它的地址。 */
data class IosBrowserCookie(val url: String, val setCookie: String) {
    // 值就是登录凭据，不能跟着日志、异常信息跑出去
    override fun toString(): String = "IosBrowserCookie"
}

/** 这个站点此刻要不要经 WebVPN 打开。图书馆与场馆只有校内能直连，一律走 WebVPN。 */
fun IosCampusSession.browserUsesGateway(site: LoginType): Boolean =
    accounts.browserUsesGateway(epoch, accountId, site)

/**
 * 打开网页前取它要用的登录 Cookie。[url]、[then] 是最终要加载的地址（要走 WebVPN 的已经换好）。
 *
 * 只给学校的网站，别的网址一条不给；账号中途换了也不给。会先把统一认证的登录态补新，可能弹短信验证，
 * 所以只在用户点开网页时调。补不上不算错：照样能打开，在网页里自己登录。
 */
suspend fun IosCampusSession.browserCookies(url: String, then: String = ""): List<IosBrowserCookie> {
    val host = parseUrl(url)?.host?.lowercase()
    if (!browserCarriesCampusSession(host, destinationHost = null, url = url)) return emptyList()
    val viaGateway = host == WebVpnUrl.INSTITUTION
    val plain = if (viaGateway) iosWebVpn.fromVpnUrl(url) ?: url else url
    val plainThen = iosWebVpn.fromVpnUrl(then) ?: then
    return withContext(Dispatchers.Default) {
        when {
            VenueBrowserLinks.isOrder(plain, plainThen) -> handOff(url, BrowserLoginScope.VENUE_ORDER)
            parseUrl(plain)?.host?.lowercase() in LMS_HOSTS -> {
                prepareLmsWeb()
                // 刚登过一次，后面只取现成的；再走目录那条会用同一个密码又登一次
                handOff(url, if (viaGateway) BrowserLoginScope.TARGET_ONLY else BrowserLoginScope.SCHOOL_LINK)
            }
            // 第二课堂的活动页有自己的网关登录态，别的 WebVPN 地址在这一步拿不到东西
            viaGateway -> handOff(url, BrowserLoginScope.SCHOOL_LINK).ifEmpty { handOff(url, BrowserLoginScope.DIRECTORY_TAP) }
            else -> handOff(url, BrowserLoginScope.DIRECTORY_TAP)
        }
    }
}

private val LMS_HOSTS = setOf("lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn")

/** 思源学堂的网页用另一套登录，单独补新。 */
private suspend fun IosCampusSession.prepareLmsWeb() {
    try {
        accounts.prepareLmsBrowserSso(epoch, accountId)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        // 学堂的网页自己也能登录
    }
}

private suspend fun IosCampusSession.handOff(url: String, scope: BrowserLoginScope): List<IosBrowserCookie> =
    BrowserSessionHandoff(url, this::isCurrent) { call { it.browserCookieInstalls(url, scope) } }
        .consume(url)
        .map { IosBrowserCookie(it.url, it.line) }
