package com.xjtu.toolbox.core.net.webdav

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.core.net.webdav.WebDavClientSupport.applyAuth
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.encodeURLPathPart
import io.ktor.http.isSuccess

/** 服务端返回 HTTP 412（`If-Match` / `If-None-Match` 条件写入冲突）。 */
class WebDavPreconditionFailedException(message: String) : IllegalStateException(message)

/** 远端指定相对路径对象不存在（HTTP 404）。 */
class WebDavNotFoundException(message: String) : IllegalStateException(message)

/** WebDAV 对象下载结果（正文与可选响应元数据）。 */
data class WebDavObjectResult(
    val bytes: ByteArray,
    val etag: String? = null,
    val lastModified: String? = null,
) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is WebDavObjectResult &&
            bytes.contentEquals(other.bytes) &&
            etag == other.etag &&
            lastModified == other.lastModified)

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + (etag?.hashCode() ?: 0)
        result = 31 * result + (lastModified?.hashCode() ?: 0)
        return result
    }
}

internal data class WebDavObjectPath(
    val parentSegments: List<String>,
    val fileName: String,
)

internal fun parseWebDavObjectPath(relativePath: String): Result<WebDavObjectPath> {
    if (relativePath.isEmpty()) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientPathCannotBeEmpty)
    if (relativePath.any { it.isISOControl() || it == '\\' || it == '?' || it == '#' }) {
        return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientPathContainsInvalidChars)
    }
    if (relativePath.startsWith('/')) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientPathCannotStartWithSlash)
    val segments = relativePath.split('/')
    segments.forEach { seg ->
        when {
            seg.isBlank() -> return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientPathCannotContainEmptySegment)
            seg == "." || seg == ".." -> return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientPathCannotContainDotDot)
        }
    }
    return Result.success(WebDavObjectPath(segments.dropLast(1), segments.last()))
}

internal fun buildWebDavObjectUrl(t: WebDavTarget, path: WebDavObjectPath): String {
    val baseSegments = if (t.remoteDir.isEmpty()) emptyList() else t.remoteDir.split('/')
    return WebDavUrlPolicy.buildDirUrlFromSegments(t.base, baseSegments + path.parentSegments) +
        path.fileName.encodeURLPathPart()
}

private fun validateHeaderValue(name: String, value: String?): Result<String?> {
    if (value == null) return Result.success(null)
    if (value.any { it.isISOControl() }) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientHeaderContainsInvalidChars(name))
    return Result.success(value.trim().takeIf { it.isNotEmpty() })
}

/** 按相对路径流式有界读取远端对象；404 失败类型为 [WebDavNotFoundException]。 */
suspend fun WebDavClient.getObject(
    config: WebDavConfig,
    relativePath: String,
    maxBytes: Long = WebDavClient.DEFAULT_MAX_DOWNLOAD_BYTES,
): Result<WebDavObjectResult> {
    if (maxBytes <= 0L) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientDownloadLimitMustBePositive)
    val path = parseWebDavObjectPath(relativePath).getOrElse { return Result.failure(it) }
    return withClient(config) { client, t ->
        val url = buildWebDavObjectUrl(t, path)
        client.prepareRequest(url) {
            method = HttpMethod.Get
            timeout { requestTimeoutMillis = TRANSFER_TIMEOUT_MS }
            applyAuth(t)
        }.execute { resp ->
            WebDavClientSupport.guardStatus(resp.status)
            if (resp.status == HttpStatusCode.NotFound) throw WebDavNotFoundException(NetworkStrings.current.webdavObjectClientRemoteObjectNotFound)
            if (!resp.status.isSuccess()) error(NetworkStrings.current.webdavObjectClientDownloadRemoteObjectFailed(resp.status.value))
            val declared = resp.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            if (declared != null && declared > maxBytes) error(NetworkStrings.current.webdavObjectClientRemoteObjectExceedsLimit)
            val bytes = WebDavClientSupport.readBounded(resp.bodyAsChannel(), maxBytes)
            WebDavObjectResult(
                bytes = bytes,
                etag = resp.headers[HttpHeaders.ETag]?.takeIf { it.isNotBlank() },
                lastModified = resp.headers[HttpHeaders.LastModified]?.takeIf { it.isNotBlank() },
            )
        }
    }
}

/** 发送 HEAD 读取远端相对路径对象元数据；404 返回 `exists = false`。 */
suspend fun WebDavClient.headObject(
    config: WebDavConfig,
    relativePath: String,
): Result<RemoteBackupMeta> {
    val path = parseWebDavObjectPath(relativePath).getOrElse { return Result.failure(it) }
    return withClient(config) { client, t ->
        val url = buildWebDavObjectUrl(t, path)
        client.prepareRequest(url) {
            method = HttpMethod.Head
            applyAuth(t)
        }.execute { resp ->
            WebDavClientSupport.guardStatus(resp.status)
            when {
                resp.status == HttpStatusCode.NotFound -> RemoteBackupMeta(exists = false, fileName = path.fileName)
                resp.status.isSuccess() -> WebDavClientSupport.readMeta(path.fileName, resp.headers)
                else -> error(NetworkStrings.current.webdavObjectClientGetRemoteObjectInfoFailed(resp.status.value))
            }
        }
    }
}

/** 确保根目录与相对父目录存在后上传对象，支持 `If-Match` / `If-None-Match` 乐观锁。 */
suspend fun WebDavClient.putObject(
    config: WebDavConfig,
    relativePath: String,
    bytes: ByteArray,
    contentType: ContentType = ContentType.Application.OctetStream,
    ifMatch: String? = null,
    ifNoneMatch: String? = null,
    maxBytes: Long = WebDavClient.DEFAULT_MAX_DOWNLOAD_BYTES,
): Result<RemoteBackupMeta> {
    if (maxBytes <= 0L) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientUploadLimitMustBePositive)
    if (bytes.size.toLong() > maxBytes) return WebDavClientSupport.badArg(NetworkStrings.current.webdavObjectClientRemoteObjectExceedsLimit)
    val path = parseWebDavObjectPath(relativePath).getOrElse { return Result.failure(it) }
    val cleanIfMatch = validateHeaderValue(HttpHeaders.IfMatch, ifMatch).getOrElse { return Result.failure(it) }
    val cleanIfNoneMatch = validateHeaderValue(HttpHeaders.IfNoneMatch, ifNoneMatch).getOrElse { return Result.failure(it) }
    return withClient(config) { client, t ->
        val baseSegments = if (t.remoteDir.isEmpty()) emptyList() else t.remoteDir.split('/')
        WebDavClientSupport.ensureDirSegments(client, t, baseSegments + path.parentSegments)
        val url = buildWebDavObjectUrl(t, path)
        client.prepareRequest(url) {
            method = HttpMethod.Put
            timeout { requestTimeoutMillis = TRANSFER_TIMEOUT_MS }
            applyAuth(t)
            if (cleanIfMatch != null) header(HttpHeaders.IfMatch, cleanIfMatch)
            if (cleanIfNoneMatch != null) header(HttpHeaders.IfNoneMatch, cleanIfNoneMatch)
            setBody(ByteArrayContent(bytes, contentType))
        }.execute { resp ->
            WebDavClientSupport.guardStatus(resp.status)
            if (resp.status == HttpStatusCode.PreconditionFailed) {
                throw WebDavPreconditionFailedException(NetworkStrings.current.webdavObjectClientRemoteObjectVersionChanged)
            }
            if (!resp.status.isSuccess()) error(NetworkStrings.current.webdavObjectClientUploadRemoteObjectFailed(resp.status.value))
            WebDavClientSupport.readMeta(path.fileName, resp.headers, bytes.size.toLong())
        }
    }
}

/** 删除远端相对路径对象；`2xx` 返回 `true`，`404` 返回 `false`。 */
suspend fun WebDavClient.deleteObject(
    config: WebDavConfig,
    relativePath: String,
): Result<Boolean> {
    val path = parseWebDavObjectPath(relativePath).getOrElse { return Result.failure(it) }
    return withClient(config) { client, t ->
        val url = buildWebDavObjectUrl(t, path)
        client.prepareRequest(url) {
            method = HttpMethod.Delete
            applyAuth(t)
        }.execute { resp ->
            WebDavClientSupport.guardStatus(resp.status)
            when {
                resp.status.isSuccess() -> true
                resp.status == HttpStatusCode.NotFound -> false
                else -> error(NetworkStrings.current.webdavObjectClientDeleteRemoteObjectFailed(resp.status.value))
            }
        }
    }
}
