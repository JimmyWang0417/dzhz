package com.xjtu.toolbox.auth

/** 校方开放平台有两种入口，调用方只能使用自己的登录链允许的路径。 */
object CampusOAuth {
    const val HOST = "org.xjtu.edu.cn"
    const val ROOT = "/openplatform/"
    const val AUTHORIZE = "${ROOT}oauth/authorize"
    const val AUTHORIZE_SW = "${ROOT}oauth/authorizesw"
    const val URL = "https://$HOST$AUTHORIZE"
    const val SW_URL = "https://$HOST$AUTHORIZE_SW"

    fun isAuthorization(path: String) = path == AUTHORIZE || path == AUTHORIZE_SW
}
