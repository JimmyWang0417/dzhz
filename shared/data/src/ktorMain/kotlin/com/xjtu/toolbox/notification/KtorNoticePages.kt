// l10n-ignore-file
package com.xjtu.toolbox.notification

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpMethod
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.io.readByteArray

/** 调用方传入禁用重定向的公共客户端，绝不复用校园登录会话。这一端过不了人机验证，遇到就算这个来源取不到。 */
internal class KtorNoticePages(private val public: HttpClient) : NoticePages {
    private val limit = Semaphore(4)

    override suspend fun page(url: String): String = try {
        limit.withPermit {
            // 带参数的是翻页和检索，不存在就是出错；列表本身不存在才换备选路径
            request(url, mapOf("User-Agent" to NOTICE_USER_AGENT), form = null, allowMissing = "?" !in url)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        currentCoroutineContext().ensureActive()
        throw NoticeSiteBlocked("通知来源暂时取不到", failure)
    }

    override suspend fun submit(request: OaNoticeRequest): String =
        limit.withPermit { request(request.url, request.headers, request.form, allowMissing = false) }

    private suspend fun request(url: String, headers: Map<String, String>, form: String?, allowMissing: Boolean): String =
        public.prepareRequest(url) {
            headers.forEach { (name, value) -> header(name, value) }
            if (form != null) {
                method = HttpMethod.Post
                setBody(form)
            }
        }.execute { response ->
            if (response.status.value == 404 && allowMissing) return@execute ""
            check(response.status.value == 200)
            val bytes = response.bodyAsChannel().readRemaining(MAX_BYTES + 1).readByteArray()
            check(bytes.isNotEmpty() && bytes.size <= MAX_BYTES)
            bytes.decodeToString().also { html ->
                check("dynamic_challenge" !in html && "challengeId" !in html) { "通知来源需要网站验证" }
            }
        }

    private companion object {
        const val MAX_BYTES = 8L * 1024 * 1024
    }
}
