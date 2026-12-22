package com.xjtu.toolbox.benchmark

import io.ktor.client.HttpClient
import io.ktor.client.engine.curl.Curl
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsBytes
import io.ktor.http.HttpHeaders

internal data class CurlBenchReply(
    val status: Int,
    val body: ByteArray,
    val connection: String?,
    val request: String?,
)

internal class CurlBench(private val origin: String, ca: String) {
    init {
        require(Regex("https://[a-zA-Z0-9.-]+:[0-9]+").matches(origin) && ca.isNotBlank())
    }

    private val client = HttpClient(Curl) {
        followRedirects = false
        expectSuccess = false
        engine {
            sslVerify = true
            caInfo = ca
        }
        install(HttpTimeout) {
            connectTimeoutMillis = 10000
            requestTimeoutMillis = 10000
        }
    }

    suspend fun fetch(mode: String, size: Int): CurlBenchReply {
        require(mode == "fresh" || mode == "reuse")
        require(size == 4096 || size == 1048576)
        val response = client.get("$origin/bench/$mode/$size") {
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Accept, "*/*")
        }
        return CurlBenchReply(
            response.status.value,
            response.bodyAsBytes(),
            response.headers["X-Bench-Connection"],
            response.headers["X-Bench-Request"],
        )
    }

    fun close() = client.close()
}
