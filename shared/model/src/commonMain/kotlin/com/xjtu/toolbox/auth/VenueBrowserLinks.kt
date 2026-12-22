package com.xjtu.toolbox.auth

/** Logical addresses before choosing direct access or the university gateway. */
object VenueBrowserLinks {
    const val BASE = "http://202.117.17.144:8080"
    const val WEB = "$BASE/web"
    const val HOME = "$WEB/index.html"
    const val ORDER = "$WEB/pay/show.html?id="
    const val LOGIN =
        "${CampusOAuth.URL}?" +
            "responseType=code&scope=user_info&appId=1659&state=1&" +
            "redirectUri=$WEB/cas/oauth2url.html"

    fun isOrder(login: String, order: String): Boolean =
        login == LOGIN && order.startsWith(ORDER) &&
            order.drop(ORDER.length).matches(Regex("""(?:[A-Za-z0-9._~*+-]|%[a-fA-F0-9]{2})+"""))
}
