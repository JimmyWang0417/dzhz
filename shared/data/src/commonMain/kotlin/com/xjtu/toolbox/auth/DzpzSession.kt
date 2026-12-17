package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** 电子凭证系统（`dzpz.xjtu.edu.cn` 的工作流引擎）的站点会话。 */
class DzpzSession : CasSiteSession(SITE_KEY, "电子凭证", mustUseWebVpn = false) {
    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        DzpzLogin(session = client, visitorId = visitorId, cachedRsaKey = cachedRsaKey)

    override fun onLoginSuccess(login: XJTULogin) {
        (login as? DzpzLogin)?.userId?.takeIf { it.isNotEmpty() }?.let {
            localToken["user_id"] = it
        }
    }

    override fun isAuthFailureResponse(response: CasResponse, bodyPreview: String?): Boolean {
        if (super.isAuthFailureResponse(response, bodyPreview)) return true
        if (DzpzLogin.isLoginEntry(response.casUrl)) return true
        return response.isRedirect && response.casHeader("Location")?.let(response.casUrl::resolve)?.let { target ->
            DzpzLogin.isLoginEntry(target) || XJTULogin.isCasLoginUrl(target) || WebVpnUtil.isLoginLanding(target)
        } == true
    }

    /** getOSinfo 登录态下返回 `resourceid`（loginidweaver），匿名访问时该字段缺失。 */
    override suspend fun validateLogin(): Boolean = withContext(Dispatchers.IO) {
        client.casCall(DzpzLogin.userInfoRequest()).use { response ->
            if (response.code != 200) return@withContext false
            val id = DzpzLogin.parseUserId(response.casText()) ?: return@withContext false
            localToken["user_id"] = id
            true
        }
    }

    companion object {
        /** 站点 key（与其余站点同一个写法，桌面端的 `DesktopAuth.DZPZ_SITE_KEY` 就用它）。 */
        const val SITE_KEY = "dzpz"
    }
}
