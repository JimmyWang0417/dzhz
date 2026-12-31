// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** 一网通办（ywtb.xjtu.edu.cn）：消息收纳那四路（消息 / 事务中心 / 预约 / 校车）共用的站点，它们只认这里换来的 `x-id-token`。 */
class YwtbSession : CasSiteSession(SITE_KEY, "一网通办", mustUseWebVpn = LoginType.YWTB.followsNetworkByDefault) {
    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        YwtbLogin(session = client, visitorId = visitorId, cachedRsaKey = cachedRsaKey)

    override fun onLoginSuccess(login: XJTULogin) {
        (login as? YwtbLogin)?.idToken?.takeIf { it.isNotEmpty() }?.let {
            localToken["id_token"] = it
            // 登完时可能已经切了账号，旧账号的令牌不交出去
            if (owner.logins.isOpen) owner.manager.onYwtbToken?.invoke(it)
        }
    }

    /** 最近一次确认统一认证登录态（TGC）有效：在哪条路上、什么时候。换了路就当没确认过。 */
    @Volatile private var webSsoMark: Pair<SessionBackend, Long>? = null

    private fun webSsoFresh(route: SessionBackend): Boolean =
        webSsoMark?.let { (at, time) -> at === route && YwtbLogin.webSsoFresh(time, elapsedRealtimeMs()) } == true

    /**
     * 打开「官方服务」页时：把统一认证的登录态（TGC）补到可用，内置浏览器注进去才能免密进各项服务。
     *
     * 一网通办会话多半是从快照恢复的，根本不经过统一认证——它能用不代表 TGC 还活着
     * （与 [LmsSession.ensureWebSso] 同一个坑，#454）。所以探一次 [YwtbLogin.YWTB_LOGIN_URL]：
     * 带票回到一网通办 = TGC 有效（顺带续期）；停在统一认证页 = 过期，用存下的密码前台登一次（可能弹短信）。
     *
     * - 同一条路上 [YwtbLogin.webSsoFresh] 内确认过就不再探；网络出错不硬登、也不记成确认，下次进页再探。
     * - 返回 true = 确认登录态可用；false = 网络出错、结论不明（登录失败照旧抛异常）。
     * - 探活排在这条路的登录闸门后面：同一份统一认证会话上并发走免密跳转会互相串线（实测）。
     */
    @Throws(IOException::class)
    suspend fun ensureWebSso(): Boolean = whileOpen {
        val route = backend ?: return@whileOpen false
        if (webSsoFresh(route)) return@whileOpen true
        val alive = route.loginGate.withLock(foreground = true) { withContext(Dispatchers.IO) { webSsoAlive(route) } }
            ?: return@whileOpen false // 网络出错：这次不硬登、也不记成确认，交给网页自己处理
        if (!alive) {
            Log.d(TAG, "web SSO expired, re-login")
            ensureLogin(force = true, userInitiated = true)
        }
        // 途中换了路，确认的是另一边的登录态
        if (backend !== route) return@whileOpen false
        webSsoMark = route to elapsedRealtimeMs()
        true
    }

    /** true = TGC 有效；false = 停在统一认证页（过期）；null = 网络出错，结论不明。 */
    private fun webSsoAlive(owner: SessionBackend): Boolean? = try {
        owner.client.newCall(Request.Builder().url(YwtbLogin.YWTB_LOGIN_URL).get().build()).execute().use { resp ->
            YwtbLogin.webSsoAlive(resp.request.url)
        }
    } catch (e: IOException) {
        Log.w(TAG, "web SSO probe failed: ${e.message}")
        null
    }

    override fun decorateRequest(builder: Request.Builder): Request.Builder {
        val token = localToken["id_token"] ?: return builder
        builder.header(YwtbToken.HEADER, token)
        // 调用方带了学号头（目录接口等）时，用**同一个**令牌里的学号覆盖：重放时令牌可能已换成重登后的，
        // 两个身份头必须出自同一份令牌，不能一个是发起时的、一个是装饰时的
        if (builder.build().header(YwtbToken.SUBJECT_HEADER) != null) {
            YwtbToken.subject(token)?.let { builder.header(YwtbToken.SUBJECT_HEADER, it) } ?: builder.removeHeader(YwtbToken.SUBJECT_HEADER)
        }
        return builder
    }

    override fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        if (super.isAuthFailureResponse(response, bodyPreview)) return true
        val body = bodyPreview ?: return false
        return YwtbToken.expired(body)
    }

    companion object {
        const val SITE_KEY = "ywtb"
        private const val TAG = "YwtbSession"
    }
}
