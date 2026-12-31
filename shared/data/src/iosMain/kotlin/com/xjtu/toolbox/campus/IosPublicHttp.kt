@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.xjtu.toolbox.campus

import com.xjtu.toolbox.auth.publicText
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.network.APP_UA
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.UserAgent
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi

/** 公开网站用的连接：没有 Cookie、不跟跳转，绝不拿去访问要登录的页面。 */
object IosPublicHttp {
    val client: HttpClient by lazy {
        HttpClient(toolboxEngine()) {
            expectSuccess = false
            followRedirects = false
            install(UserAgent) { agent = APP_UA }
            install(HttpTimeout) {
                connectTimeoutMillis = 10_000
                requestTimeoutMillis = 20_000
            }
        }
    }

    /** 只收 HTTPS；[form] 不为 null 时发 POST。 */
    suspend fun text(url: String, form: String? = null): String = client.publicText(url, form)

    /** [url] 跳去哪里；没有跳转返回 null。 */
    suspend fun redirectOf(url: String): String? =
        client.prepareGet(url).execute { reply ->
            if (reply.status.value in 300..399) reply.headers[HttpHeaders.Location] else null
        }
}
