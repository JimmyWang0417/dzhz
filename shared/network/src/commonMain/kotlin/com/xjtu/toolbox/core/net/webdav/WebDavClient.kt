package com.xjtu.toolbox.core.net.webdav

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.core.net.webdav.WebDavClientSupport.applyAuth
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpTimeout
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
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException

/** WebDAV 同步配置；[toString] 会脱敏密码字段。 */
data class WebDavConfig(
    val serverUrl: String,
    val remoteDir: String = "dzhz-backup",
    val username: String = "",
    val password: String = "",
    val fileName: String = WebDavUrlPolicy.DEFAULT_FILE_NAME,
) {
    override fun toString(): String {
        val masked = if (password.isEmpty()) "<empty>" else "***"
        return "WebDavConfig(serverUrl=$serverUrl, remoteDir=$remoteDir, username=$username, password=$masked, fileName=$fileName)"
    }
}

/** 远端备份文件元数据。 */
data class RemoteBackupMeta(
    val exists: Boolean,
    val fileName: String,
    val sizeBytes: Long? = null,
    val lastModified: String? = null,
    val etag: String? = null,
    val dirExists: Boolean = true,
)

/** 构造关闭重定向且带统一超时的 WebDAV 专用 Ktor 客户端。 */
fun createWebDavHttpClient(engine: HttpClientEngine = toolboxEngine()): HttpClient =
    HttpClient(engine) {
        expectSuccess = false
        followRedirects = false
        install(HttpTimeout) {
            connectTimeoutMillis = 15_000
            requestTimeoutMillis = 60_000
            socketTimeoutMillis = 30_000
        }
    }

/** 传整份备份允许的总时长：几十 MB 走校园网上行，一分钟传不完。断流另有 30 秒的收发超时管。 */
internal const val TRANSFER_TIMEOUT_MS = 15 * 60_000L

/** 极简 KMP WebDAV 客户端：探测、元数据、逐级建目录上传与流式有界下载。 */
class WebDavClient internal constructor(
    private val ownsClient: Boolean,
    private val ownedClientProvider: () -> OwnedWebDavClient,
) {
    constructor() : this(
        ownsClient = true,
        ownedClientProvider = { createOwnedWebDavClient() },
    )

    constructor(
        clientProvider: () -> HttpClient,
        ownsClient: Boolean = true,
    ) : this(
        ownsClient = ownsClient,
        ownedClientProvider = {
            val client = clientProvider()
            OwnedWebDavClient(client = client, engine = if (ownsClient) client.engine else null)
        },
    )

    companion object {
        const val DEFAULT_MAX_DOWNLOAD_BYTES: Long = 64L * 1024 * 1024

        fun createHttpClient(engine: HttpClientEngine = toolboxEngine()): HttpClient = createWebDavHttpClient(engine)
    }

    /** 探测目录可达性与鉴权状态；子目录返回 404 时补探主目录，区分「待自动创建」与「地址无效」。 */
    suspend fun testConnection(config: WebDavConfig): Result<RemoteBackupMeta> =
        withClient(config) { client, t ->
            val url = WebDavUrlPolicy.buildDirUrl(t.base, t.remoteDir)
            val status = client.prepareRequest(url) {
                method = WebDavClientSupport.PROPFIND
                header(HttpHeaders.Depth, "0")
                applyAuth(t)
            }.execute { resp ->
                WebDavClientSupport.guardStatus(resp.status)
                resp.status
            }
            when {
                status == HttpStatusCode.NotFound -> handleMissingTargetDir(client, t)
                WebDavClientSupport.isProbeOk(status) -> fetchMeta(client, t)
                else -> error(NetworkStrings.current.webdavClientConnectionFailed(status.value))
            }
        }

    private suspend fun handleMissingTargetDir(client: HttpClient, t: WebDavTarget): RemoteBackupMeta {
        if (t.remoteDir.isEmpty()) error(NetworkStrings.current.webdavClientRootDirMissing)
        WebDavClientSupport.verifyRootDir(client, t)
        return RemoteBackupMeta(exists = false, fileName = t.fileName, dirExists = false)
    }

    /** 发送 HEAD 读取目标备份文件元数据；404 返回 `exists = false`。 */
    suspend fun fetchMetadata(config: WebDavConfig): Result<RemoteBackupMeta> =
        withClient(config) { client, t -> fetchMeta(client, t) }

    /** 逐级创建远端目录（MKCOL）并上传 zip 备份（PUT）；超限或非法上限在发请求前拒绝。 */
    suspend fun upload(
        config: WebDavConfig,
        bytes: ByteArray,
        maxBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
    ): Result<RemoteBackupMeta> {
        if (maxBytes <= 0L) return WebDavClientSupport.badArg(NetworkStrings.current.webdavClientUploadLimitMustBePositive)
        if (bytes.size.toLong() > maxBytes) return WebDavClientSupport.badArg(NetworkStrings.current.webdavClientBackupExceedsSizeLimit)
        return withClient(config) { client, t ->
            WebDavClientSupport.ensureDir(client, t)
            val url = WebDavUrlPolicy.buildFileUrl(t.base, t.remoteDir, t.fileName)
            client.prepareRequest(url) {
                method = HttpMethod.Put
                timeout { requestTimeoutMillis = TRANSFER_TIMEOUT_MS }
                applyAuth(t)
                setBody(ByteArrayContent(bytes, ContentType.Application.Zip))
            }.execute { resp ->
                WebDavClientSupport.guardStatus(resp.status)
                if (!resp.status.isSuccess()) error(NetworkStrings.current.webdavClientUploadBackupFailed(resp.status.value))
                WebDavClientSupport.readMeta(t.fileName, resp.headers, bytes.size.toLong())
            }
        }
    }

    /** 流式有界下载远端备份文件，超限立即中止避免 OOM。 */
    suspend fun download(config: WebDavConfig, maxBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES): Result<ByteArray> {
        if (maxBytes <= 0L) return WebDavClientSupport.badArg(NetworkStrings.current.webdavClientDownloadLimitMustBePositive)
        return withClient(config) { client, t ->
            val url = WebDavUrlPolicy.buildFileUrl(t.base, t.remoteDir, t.fileName)
            client.prepareRequest(url) {
                method = HttpMethod.Get
                timeout { requestTimeoutMillis = TRANSFER_TIMEOUT_MS }
                applyAuth(t)
            }.execute { resp ->
                WebDavClientSupport.guardStatus(resp.status)
                if (resp.status == HttpStatusCode.NotFound) error(NetworkStrings.current.webdavClientRemoteBackupNotFound)
                if (!resp.status.isSuccess()) error(NetworkStrings.current.webdavClientDownloadBackupFailed(resp.status.value))
                val declared = resp.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                if (declared != null && declared > maxBytes) error(NetworkStrings.current.webdavClientRemoteBackupExceedsLimit)
                WebDavClientSupport.readBounded(resp.bodyAsChannel(), maxBytes)
            }
        }
    }

    internal suspend fun <T> withClient(config: WebDavConfig, block: suspend (HttpClient, WebDavTarget) -> T): Result<T> {
        val t = WebDavClientSupport.validateConfig(config).getOrElse { return Result.failure(it) }
        return try {
            val owned = ownedClientProvider()
            val value = try {
                block(owned.client, t)
            } finally {
                if (ownsClient) owned.close()
            }
            Result.success(value)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: WebDavPreconditionFailedException) {
            Result.failure(WebDavPreconditionFailedException(WebDavClientSupport.errorMessage(failure, t)))
        } catch (failure: WebDavNotFoundException) {
            Result.failure(WebDavNotFoundException(WebDavClientSupport.errorMessage(failure, t)))
        } catch (failure: Throwable) {
            Result.failure(IllegalStateException(WebDavClientSupport.errorMessage(failure, t)))
        }
    }

    private suspend fun fetchMeta(client: HttpClient, t: WebDavTarget): RemoteBackupMeta {
        val url = WebDavUrlPolicy.buildFileUrl(t.base, t.remoteDir, t.fileName)
        return client.prepareRequest(url) {
            method = HttpMethod.Head
            applyAuth(t)
        }.execute { resp ->
            WebDavClientSupport.guardStatus(resp.status)
            when {
                resp.status == HttpStatusCode.NotFound -> RemoteBackupMeta(exists = false, fileName = t.fileName)
                resp.status.isSuccess() -> WebDavClientSupport.readMeta(t.fileName, resp.headers)
                else -> error(NetworkStrings.current.webdavClientGetBackupInfoFailed(resp.status.value))
            }
        }
    }
}
