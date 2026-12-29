// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.platform.Log
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.Request
import okhttp3.Response

/** 加餐券系统（`egc.xjtu.edu.cn`）的站点会话。 */
class CouponSession : CasSiteSession(SITE_KEY, "餐券系统", mustUseWebVpn = LoginType.COUPON.followsNetworkByDefault) {
    override fun createLogin(client: OkHttpClient, visitorId: String?, cachedRsaKey: String?): XJTULogin =
        CouponLogin(session = client.withCouponTimeouts(), visitorId = visitorId, cachedRsaKey = cachedRsaKey)

    override fun onLoginSuccess(login: XJTULogin) {
        (login as? CouponLogin)?.authToken?.takeIf { it.isNotBlank() }?.let {
            localToken["auth_token"] = it
        }
    }

    override fun decorateRequest(builder: Request.Builder): Request.Builder {
        localToken["auth_token"]?.let { builder.header("Authorization", it) }
        return builder
    }

    override fun isAuthFailureResponse(response: Response, bodyPreview: String?): Boolean {
        if (super.isAuthFailureResponse(response, bodyPreview)) return true
        val body = bodyPreview ?: return false
        return CouponLogin.isAuthFailureBody(body)
    }

    companion object {
        /** 站点 key（与其余站点同一个写法，桌面端的 `DesktopAuth.COUPON_SITE_KEY` 就用它）。 */
        const val SITE_KEY = "coupon"
    }
}

private const val COUPON_TAG = "CouponLogin"

private fun OkHttpClient.withCouponTimeouts(): OkHttpClient =
    newBuilder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .callTimeout(120, TimeUnit.SECONDS)
        .addInterceptor { chain ->
            val request = chain.request()
            // 不自设 UA，用全局的 APP_UA（见 HttpClients）
            val requestWithBrowserHeaders = request.newBuilder()
                .header(
                    "Accept",
                    request.header("Accept")
                        ?: "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8"
                )
                .header("Accept-Language", request.header("Accept-Language") ?: "zh-CN,zh;q=0.9,en;q=0.8")
                .build()
            val start = System.nanoTime()
            Log.d(COUPON_TAG, "HTTP start ${requestWithBrowserHeaders.method} ${requestWithBrowserHeaders.url.redactCouponCallback()}")
            try {
                val response = chain.proceed(requestWithBrowserHeaders)
                val elapsedMs = (System.nanoTime() - start) / 1_000_000
                Log.d(COUPON_TAG, "HTTP end ${response.code} ${requestWithBrowserHeaders.url.redactCouponCallback()} ${elapsedMs}ms")
                response
            } catch (e: IOException) {
                val elapsedMs = (System.nanoTime() - start) / 1_000_000
                Log.e(COUPON_TAG, "HTTP fail ${requestWithBrowserHeaders.url.redactCouponCallback()} ${elapsedMs}ms ${e.javaClass.simpleName}: ${e.message}", e)
                throw e
            }
        }
        .build()

private fun String.redactCouponCallback(): String =
    replace(Regex("""code=[^&#]+"""), "code=<redacted>")
        .replace(Regex("""employeeNo=[^&#]+"""), "employeeNo=<redacted>")

private fun okhttp3.HttpUrl.redactCouponCallback(): String = toString().redactCouponCallback()
