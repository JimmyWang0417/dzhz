// l10n-ignore-file
package com.xjtu.toolbox.pay

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

class PaymentCodeApi(site: SiteSession) : PaymentCodeSource by PaymentCodeApiCore(
    authenticated = { !site.localToken["access_token"].isNullOrEmpty() },
    send = { endpoint, json ->
        val token = site.localToken["access_token"]
            ?: throw RuntimeException("校园卡未登录，无法获取付款码")
        val request = Request.Builder().url(endpoint.url)
            .header("synjones-auth", "bearer $token")
        endpoint.headers.forEach { (key, value) -> request.header(key, value) }
        if (json != null) request.post(json.toRequestBody("application/json;charset=utf-8".toMediaType()))
        site.executeQuery(request.build()).use { response ->
            response.body?.string() ?: throw RuntimeException("空响应")
        }
    },
)
