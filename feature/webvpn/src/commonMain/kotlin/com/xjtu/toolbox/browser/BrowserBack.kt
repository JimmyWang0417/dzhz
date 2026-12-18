package com.xjtu.toolbox.browser

import io.ktor.http.URLProtocol
import io.ktor.http.Url

private val authPath = Regex("""login|oauth|/cas([/_.-]|$)|/sso([/_.-]|$)""")

/** Skip authentication redirects and one-use callbacks when returning to the previous webpage. */
fun isBrowserAuthHop(url: String): Boolean {
    val uri = runCatching { Url(url) }.getOrNull() ?: return false
    if (uri.protocol != URLProtocol.HTTP && uri.protocol != URLProtocol.HTTPS) return false
    val host = uri.host.lowercase()
    val params = uri.encodedQuery.split('&').map { it.substringBefore('=') }
    return host == "login.xjtu.edu.cn" || host == "cas.xjtu.edu.cn" ||
        "ticket" in params || ("code" in params && "state" in params) ||
        authPath.containsMatchIn(uri.encodedPath.lowercase())
}

/** Return null at the beginning of history so the caller can close the browser. */
fun browserBackSteps(currentIndex: Int, requested: Int, urlAt: (Int) -> String?): Int? {
    if (requested > 1) return requested.takeIf { it <= currentIndex }
    for (i in currentIndex - 1 downTo 0) {
        val url = urlAt(i) ?: continue
        if (!isBrowserAuthHop(url)) return currentIndex - i
    }
    return null
}
