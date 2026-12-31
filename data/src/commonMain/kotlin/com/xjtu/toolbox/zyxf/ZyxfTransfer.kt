package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.media.copyDownloadChunks
import com.xjtu.toolbox.util.safeDocumentName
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
class ZyxfTransfer(private val client: HttpClient) {
    suspend fun list(folderId: Int, sort: ZyxfApi.Sort, desc: Boolean): List<ZyxfApi.Entry> = fetch(ZyxfApi.folderQuery(folderId, sort, desc))

    suspend fun search(keyword: String): ZyxfApi.SearchResult = fetch(ZyxfApi.searchQuery(keyword))

    internal suspend fun <T> fetch(query: ZyxfApi.Query<T>): T = client.prepareGet(query.url) {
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
        val base = safeDocumentName(link.name)
        val fileName = if (ext.matches(Regex("[a-zA-Z0-9]{1,12}")) && !base.endsWith(".$ext", true)) {
            "$base.$ext"
        } else base
        client.prepareGet(link.url) {
            timeout { requestTimeoutMillis = 240_000 }
        }.execute { response ->
            check(response.status.value == 200)
            response.contentLength()?.let { check(it == link.sizeBytes) }
            response.bodyAsChannel().copyDownloadChunks(link.sizeBytes) { bytes, offset ->
                if (offset == 0L) {
                    val mime = response.headers[HttpHeaders.ContentType].orEmpty()
                    check(!isHtmlDisguisedAsFile(mime, response.headers[HttpHeaders.ContentDisposition], bytes))
                }
                write(bytes)
            }
        }
        currentCoroutineContext().ensureActive()
        return FileMetadata(fileName, link.mimeType, link.sizeBytes, fileId)
    }

    data class FileMetadata(val name: String, val mime: String, val size: Long, val id: Int)

    private companion object {
        const val MAX_JSON = 8L * 1024 * 1024
    }
}
