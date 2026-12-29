// l10n-ignore-file
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.stringValue
import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLProtocol
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.http.parseUrl
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.json.jsonObject

/**
 * 纯 KMP 的 DeepSeek 独立 OCR 客户端（`/v1/tools/ocr`），与 `jvmAndAndroidMain/DeepSeekOcr.kt` 对齐。
 * - `purpose="text_recognition"` 严格排在 `file` 分片之前。
 * - 强制 `baseUrl` 为不含 userinfo/fragment 的 `https://`。
 * - 遇空白页或可重试错误最多尝试 3 次，并按页合并首个非空文本。
 */
class KtorDeepSeekOcr(
    private val apiKey: String,
    private val baseUrl: String = AgentConfig.DEEPSEEK_BASE_URL,
    private val client: HttpClient = defaultClient,
    private val current: () -> Boolean = { true },
) : AgentOcrClient {

    override suspend fun recognize(fileName: String, bytes: ByteArray): AgentOcrClient.Result {
        var merged: MutableList<String>? = null
        var lastFailure: AgentOcrClient.Result.Failed? = null
        repeat(ATTEMPTS) {
            when (val r = once(fileName, bytes)) {
                is AgentOcrClient.Result.Failed -> lastFailure = r
                is AgentOcrClient.Result.Ok -> {
                    val pages = merged?.also { m ->
                        r.pages.forEachIndexed { i, t ->
                            if (i < m.size && m[i].isBlank()) m[i] = t
                        }
                    } ?: r.pages.toMutableList().also { merged = it }
                    if (pages.none { it.isBlank() }) return AgentOcrClient.Result.Ok(pages)
                }
            }
            if (lastFailure?.retryable == false) return lastFailure!!
        }
        return merged?.let { AgentOcrClient.Result.Ok(it) }
            ?: lastFailure
            ?: AgentOcrClient.Result.Failed("network")
    }

    private val AgentOcrClient.Result.Failed.retryable: Boolean
        get() = reason == "timeout" ||
            reason == "rate_limited" ||
            reason.startsWith("server_") ||
            reason == "network"

    private suspend fun once(fileName: String, bytes: ByteArray): AgentOcrClient.Result = withContext(Dispatchers.IO) {
        requireCurrent()
        val key = validatedApiKey() ?: return@withContext AgentOcrClient.Result.Failed("api_key_missing")
        val trimmedBase = validatedBaseUrl() ?: return@withContext AgentOcrClient.Result.Failed("invalid_base_url")
        // 文档要求 purpose 在 file 之前
        val multipart = buildMultipart(sanitizeFileName(fileName), bytes)
        try {
            client.preparePost("$trimmedBase/v1/tools/ocr") {
                bearerAuth(key)
                setBody(multipart)
            }.execute { resp -> readOcrResponse(resp) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AgentOcrClient.Result.Failed(if (isTimeout(e)) "timeout" else "network")
        }
    }

    private fun validatedApiKey(): String? =
        apiKey.trim().takeIf { it.isNotBlank() && it.none(Char::isISOControl) }

    private fun validatedBaseUrl(): String? {
        val trimmedBase = baseUrl.trim().trimEnd('/')
        val parsed = parseUrl(trimmedBase) ?: return null
        val invalid = parsed.protocol != URLProtocol.HTTPS || parsed.host.isBlank() ||
            !parsed.user.isNullOrEmpty() || !parsed.password.isNullOrEmpty() || parsed.fragment.isNotEmpty()
        return if (invalid) null else trimmedBase
    }

    private fun buildMultipart(safeName: String, bytes: ByteArray): MultiPartFormDataContent =
        MultiPartFormDataContent(
            formData {
                append("purpose", "text_recognition")
                append(
                    "file",
                    bytes,
                    Headers.build {
                        append(HttpHeaders.ContentType, ContentType.Application.OctetStream.toString())
                        append(HttpHeaders.ContentDisposition, "form-data; name=\"file\"; filename=\"$safeName\"")
                    },
                )
            },
        )

    private suspend fun readOcrResponse(resp: io.ktor.client.statement.HttpResponse): AgentOcrClient.Result {
        requireCurrent()
        val len = resp.contentLength()
        if (len != null && len > MAX_RESPONSE_BYTES) {
            return AgentOcrClient.Result.Failed("response_too_large")
        }
        val rawBytes = resp.bodyAsChannel().readRemaining(MAX_RESPONSE_BYTES + 1).readByteArray()
        requireCurrent()
        if (rawBytes.size.toLong() > MAX_RESPONSE_BYTES) {
            return AgentOcrClient.Result.Failed("response_too_large")
        }
        return parseOcrResponse(resp.status.isSuccess(), resp.status.value, rawBytes.decodeToString().trim())
    }

    private fun parseOcrResponse(success: Boolean, statusCode: Int, text: String): AgentOcrClient.Result {
        // 识别期间服务端发换行保活，正文前可能有空白
        val json = runCatching { AppJson.parseToJsonElement(text).jsonObject }.getOrNull()
        val message = json?.obj("error")?.get("message")?.stringValue
        if (!success) return AgentOcrClient.Result.Failed(reasonOf(statusCode, message))
        if (json == null) return AgentOcrClient.Result.Failed("bad_response")
        if (message != null) return AgentOcrClient.Result.Failed(message)
        val rawPages = json.arr("pages")
        if (rawPages.isNullOrEmpty()) return AgentOcrClient.Result.Failed("bad_response")
        val pages = rawPages.map { entry ->
            val obj = entry as? kotlinx.serialization.json.JsonObject
                ?: return AgentOcrClient.Result.Failed("bad_response")
            clean(obj["text"].safeStringOrNull().orEmpty())
        }
        return AgentOcrClient.Result.Ok(pages)
    }

    private fun isTimeout(e: Exception): Boolean =
        e is HttpRequestTimeoutException ||
            e is ConnectTimeoutException ||
            e is SocketTimeoutException ||
            e.message?.let { it.contains("timeout", ignoreCase = true) || it.contains("timed out", ignoreCase = true) } == true

    private fun reasonOf(code: Int, message: String?): String = when (code) {
        401 -> "api_key_invalid"
        402 -> "insufficient_balance"
        408, 504 -> "timeout"
        413 -> "file_too_large"
        429 -> "rate_limited"
        in 500..599 -> "server_$code"
        else -> message?.takeIf { it.isNotBlank() } ?: "http_$code"
    }

    private fun sanitizeFileName(raw: String): String =
        raw.replace(UNSAFE_FILENAME_RE, "_").trim().ifBlank { "document" }

    private fun requireCurrent() {
        if (!current()) throw CancellationException("账号已切换")
    }

    companion object {
        private const val ATTEMPTS = 3
        private const val MAX_RESPONSE_BYTES = 8L * 1024 * 1024
        private val UNSAFE_FILENAME_RE = Regex("""[\r\n"\\]""")

        /** 版面识别页带 `<｜ref｜>类型<｜/ref｜><｜box｜>[[坐标]]<｜/box｜>` 标记，只留文字。 */
        private val MARKUP = Regex("""<｜ref｜>.*?<｜/ref｜>|<｜box｜>.*?<｜/box｜>|<｜/?[a-z_]+｜>""")

        internal fun clean(text: String): String =
            text.replace(MARKUP, "").lines().joinToString("\n") { it.trim() }.trim()

        private val defaultClient by lazy {
            HttpClient(toolboxEngine()) {
                expectSuccess = false
                followRedirects = false
                install(HttpTimeout) {
                    connectTimeoutMillis = 10_000
                    socketTimeoutMillis = 60_000
                    requestTimeoutMillis = 190_000
                }
            }
        }
    }
}
