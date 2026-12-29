// l10n-ignore-file
package com.xjtu.toolbox.auth

// `LmsLogin` 留在原包（`com.xjtu.toolbox.lms`），文件与 `AttendanceLogin` 一样放在 `auth/` 下 —— 所以这里要显式导入。
import com.xjtu.toolbox.lms.LmsLogin
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** 思源学堂（2.0，`lms-new.xjtu.edu.cn`）的站点会话。 */
class LmsSession : CasSiteSession(SITE_KEY, "思源学堂", mustUseWebVpn = LoginType.LMS.followsNetworkByDefault) {

    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        LmsLogin(session = client, visitorId = visitorId, cachedRsaKey = cachedRsaKey)

    /**
     * 打开学堂网页（`lms-h5` 的作业提交页）之前调一次，让内置浏览器到那儿能直接免密进去。
     *
     * 学堂 h5 不认 App 手里的 `session` cookie：它自己的登录态在 localStorage 里，没有就走
     * `identity1.xjtu.edu.cn` → `login.xjtu.edu.cn` 换一张票。这一路免密靠统一认证的 TGC 和 identity1 的
     * 会话 cookie，可学堂会话比它们活得久（#454）。所以探一次授权入口：直接带着授权码回到学堂 = 两者都还活着；
     * 停在统一认证页 = 过期了，完整重登一次把它们补新。用户点进来的，按前台登录走（可能弹短信验证）。
     * 探活网络出错时不硬登，交给网页自己处理。
     */
    @Throws(IOException::class)
    suspend fun ensureWebSso(username: String, password: String) {
        ensureLogin(username, password, userInitiated = true)
        if (withContext(Dispatchers.IO) { webSsoAlive() }) return
        Log.d(TAG, "web SSO expired, re-login")
        ensureLogin(username, password, force = true, userInitiated = true)
    }

    private fun webSsoAlive(): Boolean = try {
        client.newCall(Request.Builder().url(LmsLogin.Pkce.create().authorizeUrl()).get().build()).execute().use { resp ->
            // 经网关时宿主是 webvpn，按解出的原站主机认
            com.xjtu.toolbox.webvpn.WebVpnUtil.originalHost(resp.request.url) == LmsLogin.HOST
        }
    } catch (e: IOException) {
        Log.w(TAG, "web SSO probe failed: ${e.message}")
        true
    }

    override fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        // 活动已结束时 /api/uploads/{id}/blob 也是 403 + 「没有权限」。
        // 这是业务拒绝，不是掉登录，按 403 重登只会空转。
        if (response.code == 403 && bodyPreview?.contains("没有权限") == true) return false
        // 网关会话失效时业务请求会拿到 200 的网关 /login 页，同样按掉登录处理
        if (response.code == 401 || XJTULogin.isCasLoginUrl(response.request.url) ||
            com.xjtu.toolbox.webvpn.WebVpnUtil.isLoginLanding(response.request.url)) return true
        if (bodyPreview != null) return XJTULogin.isAuthFailureResponse(bodyPreview)
        return false
    }

    companion object {
        /** 站点 key（与其余站点同一个写法，桌面端的 `DesktopAuth.LMS_SITE_KEY` 就用它）。 */
        const val SITE_KEY = "lms"
        private const val TAG = "LmsSession"
    }
}
