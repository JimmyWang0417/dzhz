package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal fun SessionManager.qrTransport(epoch: Long) = CasQrLogin.Transport { call ->
    withContext(Dispatchers.IO) {
        fun checkAccount() {
            ensureActive()
            if (AccountContext.switchEpoch != epoch) throw CancellationException("账号已切换")
        }
        checkAccount()
        val site = ensureSite("ywtb", userInitiated = true)
        ensureYwtbWebSso()
        checkAccount()
        val builder = Request.Builder().url(call.url)
        call.headers.forEach { (name, value) -> builder.header(name, value) }
        if (call.confirm) builder.post(ByteArray(0).toRequestBody(null))
        val request = site.decorateRequest(builder).build()
        val client = site.client.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()
        checkAccount()
        client.newCall(request).execute().use { response ->
            val body = if (call.confirm) response.body?.string().orEmpty() else ""
            checkAccount()
            CasQrLogin.Response(response.code, body, response.header("Location")?.contains("/cas/login") == true)
        }
    }
}
