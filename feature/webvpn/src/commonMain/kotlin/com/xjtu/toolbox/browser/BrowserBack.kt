package com.xjtu.toolbox.browser

import io.ktor.http.URLProtocol
import io.ktor.http.Url

private val authPath = Regex("""login|oauth|/cas([/_.-]|$)|/sso([/_.-]|$)""")

/** Skip authentication redirects and one-use callbacks when returning to the previous webpage. */
fun isBrowserAuthHop(url: String): Boolean {
    val uri = runCatching { Url(url) }.getOrNull() ?: return false
    if (uri.protocol != URLProtocol.HTTP && uri.protocol != URLProtocol.HTTPS) return false
    val host = uri.host.lowercase()
    // 解码参数名，避免把 %74icket 这样的回调当成可重载的普通页面。
    val params = uri.parameters.names().map { it.lowercase() }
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

/** The host supplies only a back action. Forward navigation and reload stay in the page. */
const val BROWSER_BACK_HOOK = """(function(b){var h=window.history;
if(!b||!h)return;
if(h.__xtbBack){h.__xtbBack(b);return;}
var go=h.go.bind(h);h.__xtbBack=function(next){b=next;};
h.back=function(){b.back(1);};
h.go=function(n){n=Number(n)||0;if(n<0)b.back(Math.max(1,Math.min(50,Math.floor(-n))));else go(n);};})"""
