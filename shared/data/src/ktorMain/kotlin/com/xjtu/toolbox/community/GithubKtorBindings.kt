// l10n-ignore-file
package com.xjtu.toolbox.community

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.*
import io.ktor.utils.io.readRemaining
import kotlin.concurrent.Volatile
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** 不携带校园 Cookie 与默认鉴权，禁用自动重定向且不重放写操作。 */
actual class GithubAuthClient(engine: HttpClientEngine) : GithubHttpTransport {
    private val http = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 15_000
            requestTimeoutMillis = 20_000
        }
    }

    fun close() = http.close()

    internal suspend fun getRest(url: String, headers: Map<String, String>): GithubHttpResponse {
        require(url.startsWith("$GITHUB_API_BASE/"))
        require(url.none { it.isWhitespace() || it.isISOControl() || it == '\\' })
        val parsed = Url(url)
        require(parsed.protocol == URLProtocol.HTTPS && parsed.host == "api.github.com" &&
            parsed.port == 443 && parsed.user == null && parsed.password == null)
        require(headers.keys.none { it.equals(HttpHeaders.Cookie, true) })
        return http.prepareGet(parsed) {
            headers.forEach { (name, value) -> header(name, value) }
        }.execute { response ->
            val limit = 2_000_000L
            val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            if (bytes.size > limit) throw IOException("响应过大")
            GithubHttpResponse(
                response.status.value,
                bytes.decodeToString(),
                response.headers[HttpHeaders.RetryAfter],
                response.headers["X-RateLimit-Remaining"],
            )
        }
    }

    override suspend fun post(url: String, headers: Map<String, String>, jsonBody: String): GithubHttpResponse {
        require(url == CommunityRepo.GRAPHQL_URL)
        return send(url, headers, ContentType.Application.Json, jsonBody)
    }

    internal suspend fun postForm(
        url: String, headers: Map<String, String>, form: Map<String, String>,
    ): GithubHttpResponse {
        require(url == CommunityRepo.LOGIN_URL + "device/code" || url == CommunityRepo.LOGIN_URL + "oauth/access_token")
        require(headers.keys.none { it.equals(HttpHeaders.Authorization, true) })
        return send(url, headers, ContentType.Application.FormUrlEncoded, form.toList().formUrlEncode())
    }

    /** 匿名拉取；GitHub 附件允许单次跳转至其私有图片地址。 */
    suspend fun picture(url: String): ByteArray? {
        val target = pictureTarget(url) ?: return null
        val asset = if (target.host == "github.com")
            attachment.matchEntire(target.encodedPath)?.groupValues?.get(1) else null
        var image: Url? = null
        val direct = http.prepareGet(target).execute { response ->
            if (asset != null && response.status == HttpStatusCode.Found) {
                val location = response.headers.getAll(HttpHeaders.Location)?.singleOrNull() ?: return@execute null
                val candidate = pictureTarget(location) ?: return@execute null
                if ((candidate.host == IMAGE_HOST || candidate.host == S3_ASSET_HOST) && candidate.fragment.isEmpty() &&
                    hostedImage.matchEntire(candidate.encodedPath)?.groupValues?.get(1) == asset) {
                    image = candidate
                }
                null
            } else response.imageBytes()
        }
        // 释放首次响应后再发起不携带原请求头的全新 GET。
        return image?.let { http.prepareGet(it).execute { response -> response.imageBytes() } } ?: direct
    }

    fun supportsPicture(url: String): Boolean = pictureTarget(url) != null

    private fun pictureTarget(raw: String): Url? {
        if (!raw.startsWith("https://", ignoreCase = true) ||
            raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        val target = runCatching { Url(raw) }.getOrNull() ?: return null
        return target.takeIf { it.protocol == URLProtocol.HTTPS && it.port == 443 &&
            it.user == null && it.password == null && it.host.lowercase() in pictureHosts }
    }

    private suspend fun io.ktor.client.statement.HttpResponse.imageBytes(): ByteArray? {
        if (status != HttpStatusCode.OK || contentType()?.contentType != "image") return null
        val limit = 8L * 1024 * 1024
        return bodyAsChannel().readRemaining(limit + 1).readByteArray().takeIf { it.isNotEmpty() && it.size <= limit }
    }

    private companion object {
        const val IMAGE_HOST = "private-user-images.githubusercontent.com"
        const val S3_ASSET_HOST = "github-production-user-asset-6210df.s3.amazonaws.com"
        const val ASSET_ID = "([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})"
        val attachment = Regex("/user-attachments/assets/$ASSET_ID")
        val hostedImage = Regex("/[0-9]+/[0-9]+-$ASSET_ID[.][a-zA-Z0-9]+")
        val pictureHosts = setOf("avatars.githubusercontent.com", "user-images.githubusercontent.com",
            IMAGE_HOST, S3_ASSET_HOST, "raw.githubusercontent.com", "github.com")
    }

    private suspend fun send(
        url: String, headers: Map<String, String>, type: ContentType, content: String,
    ): GithubHttpResponse {
        require(headers.keys.none { it.equals(HttpHeaders.Cookie, true) })
        return http.preparePost(url) {
            headers.forEach { (name, value) -> header(name, value) }
            contentType(type)
            setBody(content.encodeToByteArray())
        }.execute { response ->
            val limit = 8L * 1024 * 1024
            val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            if (bytes.size > limit) throw IOException("响应过大")
            GithubHttpResponse(response.status.value, bytes.decodeToString(),
                response.headers[HttpHeaders.RetryAfter], response.headers["X-RateLimit-Remaining"])
        }
    }
}

@Volatile internal var communityClient: GithubAuthClient? = null

internal actual val githubTransport = GithubHttpTransport { url, headers, body ->
    checkNotNull(communityClient).post(url, headers, body)
}

// 该平台从未创建过旧版图片存储。
internal actual val clearLegacyGithubImages: ((String) -> Unit)? = null

internal actual suspend fun GithubAuthClient.githubForm(
    url: String,
    headers: Map<String, String>,
    form: Map<String, String>,
): GithubHttpResponse = postForm(url, headers, form)

internal actual val githubRestTransport = GithubRestTransport { url, headers ->
    checkNotNull(communityClient).getRest(url, headers)
}
