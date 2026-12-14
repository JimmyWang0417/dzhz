package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException

/** 一网通办（ywtb.xjtu.edu.cn）：消息收纳那四路（消息 / 事务中心 / 预约 / 校车）共用的站点，它们只认这里换来的 `x-id-token`。 */
class YwtbSession : CasSiteSession(SITE_KEY, "一网通办", mustUseWebVpn = false) {
    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        YwtbLogin(session = client, visitorId = visitorId, cachedRsaKey = cachedRsaKey)

    override fun onLoginSuccess(login: XJTULogin) {
        (login as? YwtbLogin)?.idToken?.takeIf { it.isNotEmpty() }?.let {
            localToken["id_token"] = it
            manager?.onYwtbToken?.invoke(it)
        }
    }

    /** 一次「统一认证登录态（TGC）有效」的确认：属于哪个账号代数、哪一套 backend、什么时候。 */
    private class WebSsoMark(val epoch: Long, val backend: SessionBackend, val at: Long)

    /** 最近一次确认；切号、切网后归属对不上就当没确认过（切号不会清这个字段，所以读时校验）。 */
    @Volatile private var webSsoMark: WebSsoMark? = null

    private fun webSsoFresh(epoch: Long, owner: SessionBackend): Boolean {
        val mark = webSsoMark ?: return false
        return mark.epoch == epoch && mark.backend === owner && elapsedRealtimeMs() - mark.at in 0 until WEB_SSO_TTL_MS
    }

    /**
     * 打开「官方服务」页时：把统一认证的登录态（TGC）补到可用，内置浏览器注进去才能免密进各项服务。
     *
     * 一网通办会话多半是从快照恢复的，根本不经过统一认证——它能用不代表 TGC 还活着
     * （与 [LmsSession.ensureWebSso] 同一个坑，#454）。所以探一次 [YwtbLogin.YWTB_LOGIN_URL]：
     * 带票回到一网通办 = TGC 有效（顺带续期）；停在统一认证页 = 过期，用存下的密码前台登一次（可能弹短信）。
     *
     * - 同一账号、同一 backend 上 [WEB_SSO_TTL_MS] 内确认过就不再探；网络出错不硬登、也不记成确认，下次进页再探。
     * - 探活排在本 backend 的登录闸门后面：同一份统一认证会话上并发走免密跳转会互相串线（实测）。
     */
    @Throws(IOException::class)
    suspend fun ensureWebSso(username: String, password: String, accountEpoch: Long? = null) {
        // 归属在进门这一刻定下：确认结果只记给这个账号、这套 backend
        val epoch = accountEpoch ?: AccountContext.switchEpoch
        val owner = backend ?: return
        if (webSsoFresh(epoch, owner)) return
        val alive = owner.loginGate.withLock(foreground = true) { withContext(Dispatchers.IO) { webSsoAlive(owner) } }
            ?: return // 网络出错：这次不硬登、也不记成确认，交给网页自己处理
        if (!alive) {
            Log.d(TAG, "web SSO expired, re-login")
            ensureLogin(username, password, force = true, userInitiated = true, accountEpoch = epoch)
        }
        if (AccountContext.switchEpoch == epoch && backend === owner) {
            webSsoMark = WebSsoMark(epoch, owner, elapsedRealtimeMs())
        }
    }

    /** true = TGC 有效；false = 停在统一认证页（过期）；null = 网络出错，结论不明。 */
    private fun webSsoAlive(owner: SessionBackend): Boolean? = try {
        owner.client.newCall(Request.Builder().url(YwtbLogin.YWTB_LOGIN_URL).get().build()).execute().use { resp ->
            XJTULogin.casPath(resp.request.url) == null
        }
    } catch (e: IOException) {
        Log.w(TAG, "web SSO probe failed: ${e.message}")
        null
    }

    override fun decorateRequest(builder: Request.Builder): Request.Builder {
        val token = localToken["id_token"] ?: return builder
        builder.header("x-id-token", token)
        // 调用方带了学号头（目录接口等）时，用**同一个**令牌里的学号覆盖：重放时令牌可能已换成重登后的，
        // 两个身份头必须出自同一份令牌，不能一个是发起时的、一个是装饰时的
        if (builder.build().header("x-user-name") != null) {
            idTokenSub(token)?.let { builder.header("x-user-name", it) } ?: builder.removeHeader("x-user-name")
        }
        return builder
    }

    /** id_token（JWT）的 sub，即学号；解不出来返回 null。 */
    private fun idTokenSub(token: String): String? = runCatching {
        val payload = token.split(".").getOrNull(1) ?: return@runCatching null
        val json = String(java.util.Base64.getUrlDecoder().decode(payload.padEnd((payload.length + 3) / 4 * 4, '=')))
        Regex(""""sub"\s*:\s*"([^"]*)"""").find(json)?.groupValues?.get(1)
    }.getOrNull()

    override fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        if (super.isAuthFailureResponse(response, bodyPreview)) return true
        val body = bodyPreview ?: return false
        // portal-api 的 token 失效回 `"code":-1001,"message":"无效 token"`
        return """"code"\s*:\s*(401|-1001)\b""".toRegex().containsMatchIn(body) ||
            body.contains("未登录") || body.contains("登录过期")
    }

    companion object {
        const val SITE_KEY = "ywtb"
        private const val TAG = "YwtbSession"
        /** 确认过 TGC 有效后多久内不再探（与站点会话的探活窗口同为 5 分钟）。 */
        private const val WEB_SSO_TTL_MS = 5 * 60_000L
    }
}
