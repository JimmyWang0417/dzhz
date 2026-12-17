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

/** No campus cookies, default auth, redirects or replay of mutations. */
class GithubAuthClient(engine: HttpClientEngine) : GithubHttpTransport {
    private val http = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 12_000
            socketTimeoutMillis = 15_000
            requestTimeoutMillis = 20_000
        }
    }

    fun close() = http.close()

    override suspend fun post(url: String, headers: Map<String, String>, jsonBody: String): GithubHttpResponse {
        require(url == CommunityRepo.GRAPHQL_URL)
        return send(url, headers, ContentType.Application.Json, jsonBody)
    }

    internal suspend fun githubForm(
        url: String, headers: Map<String, String>, form: Map<String, String>,
    ): GithubHttpResponse {
        require(url == CommunityRepo.LOGIN_URL + "device/code" || url == CommunityRepo.LOGIN_URL + "oauth/access_token")
        require(headers.keys.none { it.equals(HttpHeaders.Authorization, true) })
        return send(url, headers, ContentType.Application.FormUrlEncoded, form.toList().formUrlEncode())
    }

    /** Community media requests have neither a session header nor a redirect handler. */
    suspend fun picture(url: String): ByteArray? {
        val target = Url(url)
        if (target.protocol != URLProtocol.HTTPS || target.port != 443 ||
            target.user != null || target.password != null ||
            target.host.lowercase() !in pictureHosts) return null
        return http.prepareGet(target).execute { response ->
            if (response.status != HttpStatusCode.OK ||
                response.contentType()?.contentType != "image") return@execute null
            val limit = 8L * 1024 * 1024
            response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
                .takeIf { it.isNotEmpty() && it.size <= limit }
        }
    }

    private companion object {
        val pictureHosts = setOf("avatars.githubusercontent.com", "user-images.githubusercontent.com",
            "private-user-images.githubusercontent.com", "raw.githubusercontent.com", "github.com")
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

internal val githubTransport = GithubHttpTransport { url, headers, body ->
    checkNotNull(communityClient).post(url, headers, body)
}

// No legacy image storage was ever created on this platform.
internal val clearLegacyGithubImages: ((String) -> Unit)? = null
