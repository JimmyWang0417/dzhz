package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * [CasQrLogin] 在安卓上怎么发请求：走一网通办会话的客户端，校外自动经 WebVPN，`x-id-token` 由会话附上。
 *
 * 扫一次码建一个。扫完到确认之间切了账号就作废，免得拿新账号去确认旧账号扫的码。
 */
internal class AppCasQrTransport(
    private val sessions: SessionManager,
    private val epoch: Long = AccountContext.switchEpoch,
) : CasQrLogin.Transport {

    private fun checkAccount() {
        check(AccountContext.switchEpoch == epoch) { AppStrings.current.qrAccountSwitched }
    }

    override suspend fun execute(request: CasQrLogin.Request): CasQrLogin.Response = withContext(Dispatchers.IO) {
        checkAccount()
        val site = sessions.ensureSite("ywtb", userInitiated = true)
        // 扫码确认认的是统一认证（login.xjtu.edu.cn）自己的登录态，一网通办会话还在不代表它没过期；
        // 和「官方服务」进页同一步，先补新（5 分钟内不重复）（#1015）
        sessions.ensureYwtbWebSso()
        checkAccount()
        val builder = Request.Builder().url(request.url)
        request.headers.forEach { (name, value) -> builder.header(name, value) }
        if (request.confirm) builder.post(ByteArray(0).toRequestBody(null))
        site.client.newCall(site.decorateRequest(builder).build()).execute().use { response ->
            CasQrLogin.Response(
                code = response.code,
                body = if (request.confirm) response.body.string() else "",
                // 落到登录页 = 统一认证没认出这台手机，电脑端不会有反应
                loginRequired = "/cas/login" in response.request.url.encodedPath,
            )
        }
    }
}

internal fun SessionManager.qrTransport(epoch: Long): CasQrLogin.Transport =
    AppCasQrTransport(this, epoch)
