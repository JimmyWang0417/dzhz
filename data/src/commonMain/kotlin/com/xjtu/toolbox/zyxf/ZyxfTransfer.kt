package com.xjtu.toolbox.zyxf

import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.readByteArray

/** Anonymous Ktor transport. Supply a cookie-free client with redirects disabled. */
internal class ZyxfTransfer(private val client: HttpClient) {
    suspend fun <T> fetch(query: ZyxfApi.Query<T>): T = client.prepareGet(query.url) {
        query.headers.forEach { (key, value) -> header(key, value) }
    }.execute { response ->
        val body = response.bodyAsChannel().readRemaining(MAX_JSON + 1).readByteArray()
        check(body.size <= MAX_JSON)
        query.result(response.status.value, body.decodeToString(throwOnInvalidSequence = true))
    }

    /** Only the verified local file descriptor and public metadata may reach the system picker. */
    suspend fun download(fileId: Int, write: (ByteArray) -> Unit): FileMetadata {
        val link = fetch(ZyxfApi.fileQuery(fileId, forDownload = true))
        require(link.url.startsWith("https://dl.zyxf.top/") && link.url.none { it <= ' ' || it == '\\' })
        require(link.sizeBytes > 0 && link.name.isNotBlank())
        val ext = link.ext.removePrefix(".")
        val base = link.name.map {
            if (it.isISOControl() || it in "\\/:*?\"<>|" || it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069') '_' else it
        }.joinToString("").trim()
        require(base.isNotEmpty() && base != "." && base != "..")
        val fileName = if (ext.matches(Regex("[a-zA-Z0-9]{1,12}")) && !base.endsWith(".$ext", true)) {
            "$base.$ext"
        } else base
        client.prepareGet(link.url) {
            timeout { requestTimeoutMillis = 240_000 }
        }.execute { response ->
            check(response.status.value == 200)
            response.contentLength()?.let { check(it == link.sizeBytes) }
            val channel = response.bodyAsChannel()
            var received = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val bytes = channel.readRemaining(CHUNK).readByteArray()
                if (bytes.isEmpty()) break
                check(bytes.size <= link.sizeBytes - received)
                if (received == 0L) {
                    val mime = response.headers[HttpHeaders.ContentType].orEmpty()
                    check(!isHtmlDisguisedAsFile(mime, response.headers[HttpHeaders.ContentDisposition], bytes))
                }
                write(bytes)
                received += bytes.size
            }
            check(received == link.sizeBytes)
        }
        currentCoroutineContext().ensureActive()
        return FileMetadata(fileName, link.mimeType, link.sizeBytes, fileId)
    }

    data class FileMetadata(val name: String, val mime: String, val size: Long, val id: Int)

    private companion object {
        const val MAX_JSON = 8L * 1024 * 1024
        const val CHUNK = 64L * 1024
    }
}
