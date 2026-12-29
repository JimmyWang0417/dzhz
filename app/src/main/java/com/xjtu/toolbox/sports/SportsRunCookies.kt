package com.xjtu.toolbox.sports

import com.xjtu.toolbox.app.l10n.AppStrings
import android.webkit.CookieManager
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.network.PersistentCookieJar
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import okhttp3.Cookie

internal fun sportsRunCookies(cookies: List<Cookie>): List<Cookie> =
    cookies.filter {
        it.domain == SportsRunWeb.HOST && it.expiresAt > System.currentTimeMillis()
    }

internal fun sportsRunExpiredCookie(cookie: Cookie): String {
    // A Domain attribute turns a host-only cookie into a domain cookie, so it cannot reliably delete it.
    val domain = if (cookie.hostOnly) "" else "Domain=${cookie.domain}; "
    return "${cookie.name}=; ${domain}Path=${cookie.path}; Max-Age=0; Secure"
}

internal const val SPORTS_RUN_WEB_ORIGIN = SportsRunWeb.ORIGIN

/** A narrow, awaited cookie lease; no CAS, WebVPN or other service cookies enter the run page. */
internal class SportsRunCookies {
    private val installed = mutableListOf<Cookie>()

    suspend fun install(site: SiteSession?, currentAccount: () -> Boolean) {
        val jar = site?.client?.cookieJar as? PersistentCookieJar ?: return
        val manager = CookieManager.getInstance()
        for (cookie in sportsRunCookies(jar.loadAllForHost(SportsRunWeb.HOST))) {
            check(currentAccount()) { AppStrings.current.sportsWebAccountSwitched }
            installed += cookie
            suspendCancellableCoroutine { continuation ->
                manager.setCookie(SPORTS_RUN_WEB_ORIGIN + cookie.path, cookie.toString()) {
                    if (continuation.isActive) continuation.resume(Unit)
                }
            }
        }
        check(currentAccount()) { AppStrings.current.sportsWebAccountSwitched }
        manager.flush()
    }

    fun release() {
        val manager = CookieManager.getInstance()
        installed.forEach { cookie ->
            manager.setCookie(SPORTS_RUN_WEB_ORIGIN + cookie.path, sportsRunExpiredCookie(cookie))
        }
        installed.clear()
        manager.flush()
    }
}
