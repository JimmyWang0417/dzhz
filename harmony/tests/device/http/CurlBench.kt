package com.xjtu.toolbox.benchmark

import io.ktor.client.HttpClient
import io.ktor.client.engine.curl.Curl
import io.ktor.client.plugins.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.HttpHeaders

internal class CurlBench(private val origin: String, ca: String) {
    init {
        require(Regex("https://[a-zA-Z0-9.-]+:[0-9]+").matches(origin) && ca.isNotBlank())
    }
    private val client = HttpClient(Curl) {
        followRedirects = false
        engine { sslVerify = true; caInfo = ca }
        install(HttpTimeout) { connectTimeoutMillis = 10000; requestTimeoutMillis = 10000 }
    }
    suspend fun fetch(mode: String, size: Int): Triple<ByteArray, String, String> {
        require(mode in listOf("fresh", "reuse") && size in listOf(4096, 1048576))
        val response = client.get("$origin/bench/$mode/$size") {
            header(HttpHeaders.AcceptEncoding, "identity")
            header(HttpHeaders.Accept, "*/*")
        }
        val bytes = response.bodyAsBytes()
        check(response.status.value == 200 && bytes.size == size)
        return Triple(bytes, response.headers["X-Bench-Connection"]!!, response.headers["X-Bench-Request"]!!)
    }
    fun close() = client.close()
}
