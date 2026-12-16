package com.xjtu.toolbox.faculty

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray

/** Anonymous client with redirection disabled. No student session is needed for faculty pages. */
internal class FacultyKtor(engine: HttpClientEngine) : FacultyDirectTransport {
    // Share only the engine. No cookies, auth defaults or redirects from other services.
    private val client = HttpClient(engine) {
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 8_000
            requestTimeoutMillis = 20_000
        }
    }

    fun close() = client.close()

    override suspend fun get(request: FacultyDirectRequest): FacultyDirectResponse {
        val (code, bytes) = fetch(request)
        return FacultyDirectResponse(code, bytes.decodeToString())
    }

    suspend fun photo(url: String): ByteArray? {
        val (code, bytes) = fetch(FacultyDirectRequest(url, mapOf("Referer" to FacultyUrls.FACULTY_HOST)))
        return bytes.takeIf { code == 200 && it.isNotEmpty() }
    }

    private suspend fun fetch(request: FacultyDirectRequest): Pair<Int, ByteArray> {
        val target = Url(request.url)
        require(target.protocol == URLProtocol.HTTPS && target.port == 443)
        require(target.user == null && target.password == null)
        require(target.host.equals(Url(FacultyUrls.FACULTY_HOST).host, true) ||
            target.host.equals(Url(FacultyUrls.HOMEPAGE_HOST).host, true))
        require(request.headers.keys.all { it == "User-Agent" || it == "Accept-Language" || it == "Referer" })
        return client.prepareGet(target) {
            request.headers.forEach { (key, value) -> header(key, value) }
        }.execute { response ->
            val status = response.status.value
            if (status !in 200..299) return@execute status to byteArrayOf()
            val limit = 8L * 1024 * 1024
            val bytes = response.bodyAsChannel().readRemaining(limit + 1).readByteArray()
            if (bytes.size > limit) throw IOException("响应过大")
            status to bytes
        }
    }
}
