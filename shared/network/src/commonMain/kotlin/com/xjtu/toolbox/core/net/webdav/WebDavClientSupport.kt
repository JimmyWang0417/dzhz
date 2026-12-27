package com.xjtu.toolbox.core.net.webdav

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.core.net.toolboxEngine
import com.xjtu.toolbox.util.LogRedact
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.basicAuth
import io.ktor.client.request.header
import io.ktor.client.request.prepareRequest
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlin.io.encoding.Base64
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** 持有 Ktor 客户端及其可选底层引擎，关闭时一并释放引擎。 */
internal class OwnedWebDavClient(
    val client: HttpClient,
    private val engine: HttpClientEngine? = null,
) {
    fun close() {
        try {
            client.close()
        } finally {
            engine?.close()
        }
    }
}

internal fun createOwnedWebDavClient(engineFactory: () -> HttpClientEngine = ::toolboxEngine): OwnedWebDavClient {
    val engine = engineFactory()
    return try {
        OwnedWebDavClient(client = createWebDavHttpClient(engine), engine = engine)
    } catch (failure: Throwable) {
        engine.close()
        throw failure
    }
}

internal data class WebDavTarget(
    val base: ValidatedWebDavUrl,
    val remoteDir: String,
    val fileName: String,
    val username: String,
    val password: String,
)

internal object WebDavClientSupport {
    private const val CHUNK_BYTES: Long = 16L * 1024
    private val REDIRECT_MSG: String get() = NetworkStrings.current.webdavSupportRedirectBlocked
    private val NET_FAIL_MSG: String get() = NetworkStrings.current.webdavSupportNetworkRequestFailed
    val PROPFIND = HttpMethod.parse("PROPFIND")
    val MKCOL = HttpMethod.parse("MKCOL")
    private val AUTH_HDR_RE = Regex("""(?i)authorization\s*[:=]\s*[^\r\n,;]+""")
    private val AUTH_SCHEME_RE = Regex("""(?i)\b(?:basic|bearer)\s+\S+""")

    fun validateConfig(c: WebDavConfig): Result<WebDavTarget> {
        val base = WebDavUrlPolicy.validateServerUrl(c.serverUrl).getOrElse { return Result.failure(it) }
        if (base.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP) return badArg(NetworkStrings.current.webdavSupportInsecurePublicHttpForbidden)
        val dir = WebDavUrlPolicy.normalizeRemoteDir(c.remoteDir).getOrElse { return Result.failure(it) }
        val file = WebDavUrlPolicy.normalizeFileName(c.fileName).getOrElse { return Result.failure(it) }
        if (c.username.any { it == ':' || it.isISOControl() }) return badArg(NetworkStrings.current.webdavSupportUsernameContainsInvalidChars)
        if (c.password.any { it.isISOControl() }) return badArg(NetworkStrings.current.webdavSupportPasswordContainsInvalidChars)
        return Result.success(WebDavTarget(base, dir, file, c.username, c.password))
    }

    fun isProbeOk(status: HttpStatusCode): Boolean =
        status.isSuccess() || status == HttpStatusCode.MethodNotAllowed || status == HttpStatusCode.NotImplemented

    suspend fun verifyRootDir(client: HttpClient, t: WebDavTarget) {
        val rootUrl = WebDavUrlPolicy.buildDirUrl(t.base, "")
        val status = client.prepareRequest(rootUrl) {
            method = PROPFIND
            header(HttpHeaders.Depth, "0")
            applyAuth(t)
        }.execute { resp ->
            guardStatus(resp.status)
            resp.status
        }
        when {
            status == HttpStatusCode.NotFound -> error(NetworkStrings.current.webdavClientRootDirMissing)
            isProbeOk(status) -> Unit
            else -> error(NetworkStrings.current.webdavSupportRootDirConnectionFailed(status.value))
        }
    }

    suspend fun ensureDir(client: HttpClient, t: WebDavTarget) {
        if (t.remoteDir.isEmpty()) return
        ensureDirSegments(client, t, t.remoteDir.split('/'))
    }

    suspend fun ensureDirSegments(client: HttpClient, t: WebDavTarget, segments: List<String>) {
        if (segments.isEmpty()) return
        if (targetDirExists(client, t, segments)) return
        for (index in segments.indices) {
            createDirSegment(client, t, segments.subList(0, index + 1))
        }
    }

    private suspend fun targetDirExists(client: HttpClient, t: WebDavTarget, segments: List<String>): Boolean {
        val url = WebDavUrlPolicy.buildDirUrlFromSegments(t.base, segments)
        val status = client.prepareRequest(url) {
            method = PROPFIND
            header(HttpHeaders.Depth, "0")
            applyAuth(t)
        }.execute { resp ->
            guardStatus(resp.status)
            resp.status
        }
        return when {
            status.isSuccess() -> true
            status == HttpStatusCode.NotFound ||
                status == HttpStatusCode.MethodNotAllowed ||
                status == HttpStatusCode.NotImplemented -> false
            else -> error(NetworkStrings.current.webdavSupportCheckRemoteDirFailed(status.value))
        }
    }

    private suspend fun createDirSegment(client: HttpClient, t: WebDavTarget, segments: List<String>) {
        val url = WebDavUrlPolicy.buildDirUrlFromSegments(t.base, segments)
        client.prepareRequest(url) {
            method = MKCOL
            applyAuth(t)
        }.execute { resp ->
            guardStatus(resp.status)
            when {
                resp.status.isSuccess() || resp.status == HttpStatusCode.MethodNotAllowed -> Unit
                resp.status == HttpStatusCode.Conflict -> error(NetworkStrings.current.webdavSupportCreateRemoteDirFailedParentMissing)
                else -> error(NetworkStrings.current.webdavSupportCreateRemoteDirFailed(resp.status.value))
            }
        }
    }

    suspend fun readBounded(channel: ByteReadChannel, maxBytes: Long): ByteArray {
        val out = Buffer()
        while (true) {
            currentCoroutineContext().ensureActive()
            val rem = maxBytes - out.size
            val limit = when {
                rem >= CHUNK_BYTES -> CHUNK_BYTES
                rem <= 0L -> 1L
                else -> rem + 1L
            }
            if (out.transferFrom(channel.readRemaining(limit)) == 0L) break
            if (out.size > maxBytes) error(NetworkStrings.current.webdavClientRemoteBackupExceedsLimit)
        }
        return out.readByteArray()
    }

    fun readMeta(fileName: String, headers: Headers, fixedSize: Long? = null): RemoteBackupMeta =
        RemoteBackupMeta(
            exists = true,
            fileName = fileName,
            sizeBytes = fixedSize ?: headers[HttpHeaders.ContentLength]?.toLongOrNull()?.takeIf { it >= 0L },
            lastModified = headers[HttpHeaders.LastModified]?.takeIf { it.isNotBlank() },
            etag = headers[HttpHeaders.ETag]?.takeIf { it.isNotBlank() },
        )

    fun HttpRequestBuilder.applyAuth(t: WebDavTarget) {
        if (t.username.isNotEmpty() || t.password.isNotEmpty()) basicAuth(t.username, t.password)
    }

    fun guardStatus(status: HttpStatusCode) {
        if (status.value in 300..399) error(REDIRECT_MSG)
        if (status.value == 401 || status.value == 403) error(NetworkStrings.current.webdavSupportAuthFailed(status.value))
    }

    fun errorMessage(failure: Throwable, t: WebDavTarget): String = when (failure) {
        is HttpRequestTimeoutException -> NetworkStrings.current.webdavSupportRequestTimeout
        is ConnectTimeoutException -> NetworkStrings.current.webdavSupportConnectTimeout
        is SocketTimeoutException -> NetworkStrings.current.webdavSupportSocketTimeout
        else -> sanitize(failure.message, t)
    }

    fun badArg(msg: String): Result<Nothing> = Result.failure(IllegalArgumentException(msg))

    private fun sanitize(raw: String?, t: WebDavTarget): String {
        if (raw.isNullOrBlank()) return NET_FAIL_MSG
        var s = raw.replace(AUTH_HDR_RE, "Authorization: <redacted>").replace(AUTH_SCHEME_RE, "<redacted>")
        if (t.password.isNotEmpty()) s = s.replace(t.password, "***")
        if (t.username.isNotEmpty() || t.password.isNotEmpty()) {
            s = s.replace(Base64.encode("${t.username}:${t.password}".encodeToByteArray()), "***")
        }
        return LogRedact.redact(s).trim().ifEmpty { NET_FAIL_MSG }
    }
}
