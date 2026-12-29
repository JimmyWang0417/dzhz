// l10n-ignore-file
package com.xjtu.toolbox.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * 西交学生智慧社区 ss.xjtu.edu.cn（活动报名，金智 EMAP）。公网可直连。
 * 应用首页 → ss 发起 CAS OAuth2（client_id=1707）→ org 中转 → pubauthapp 落地写 `_WEU` → 回应用首页，
 * 之后还要像页面脚本那样调 getSelRoleConfig + getMenuInfo 把角色写进会话，否则要身份的接口一律 403。
 */
class SsSession : CasSiteSession(SITE_KEY, "智慧社区", mustUseWebVpn = LoginType.SS.followsNetworkByDefault) {
    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        SsLogin(client, visitorId, cachedRsaKey)

    /** EMAP 会话失效时接口被 302 到 CAS 或回一张 HTML 页。 */
    override fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean =
        super.isAuthFailureResponse(response, bodyPreview) || response.redirectsToLogin() ||
            (response.request.url.encodedPath.endsWith(".do") && response.request.url.encodedPath.contains("Controller") &&
                response.header("Content-Type")?.contains("text/html", ignoreCase = true) == true)

    /** 首页匿名或未选角色时也是 200，探活必须打一个要身份的接口。 */
    override suspend fun validateLogin(): Boolean = withContext(Dispatchers.IO) {
        SsLogin.validate(client)
    }

    companion object {
        const val SITE_KEY = "ss"
        const val HOST = SsLogin.HOST
        const val APP_NAME = SsLogin.APP_NAME
        const val APP_BASE = SsLogin.APP_BASE
        const val APP_INDEX = SsLogin.APP_INDEX
        const val LOGIN_URL = SsLogin.LOGIN_URL
    }
}
