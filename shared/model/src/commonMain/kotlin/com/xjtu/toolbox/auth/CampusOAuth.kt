package com.xjtu.toolbox.auth

/** 校方开放平台有两种授权入口，各登录链仅允许访问自身白名单对应的路径。 */
object CampusOAuth {
    const val HOST = "org.xjtu.edu.cn"
    const val ROOT = "/openplatform/"
    const val AUTHORIZE = "${ROOT}oauth/authorize"
    const val AUTHORIZE_SW = "${ROOT}oauth/authorizesw"
    const val URL = "https://$HOST$AUTHORIZE"
    const val SW_URL = "https://$HOST$AUTHORIZE_SW"

    fun isAuthorization(path: String) = path == AUTHORIZE || path == AUTHORIZE_SW
}
