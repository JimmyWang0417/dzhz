package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavClient
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy

/** 远端存档备份通道抽象，供 WebDAV 及后续通道实现共用。 */
interface RemoteBackupChannel {
    val id: String
    val displayName: String

    suspend fun testConnection(): Result<RemoteBackupMeta>
    suspend fun fetchMetadata(): Result<RemoteBackupMeta>
    suspend fun uploadArchive(zipBytes: ByteArray): Result<RemoteBackupMeta>
    suspend fun downloadArchive(): Result<ByteArray>
}

/** 基于 WebDAV 的远端存档备份通道。 */
class WebDavBackupChannel(
    private val store: WebDavSyncStore,
    private val client: WebDavClient = WebDavClient(),
) : RemoteBackupChannel {

    override val id: String = "webdav"
    override val displayName: String = "WebDAV"

    override suspend fun testConnection(): Result<RemoteBackupMeta> =
        testConnection(store.toWebDavConfig())

    suspend fun testConnection(config: WebDavConfig): Result<RemoteBackupMeta> {
        val valid = validateConfig(config).getOrElse { return Result.failure(it) }
        return client.testConnection(valid)
    }

    override suspend fun fetchMetadata(): Result<RemoteBackupMeta> =
        fetchMetadata(store.toWebDavConfig())

    suspend fun fetchMetadata(config: WebDavConfig): Result<RemoteBackupMeta> {
        val valid = validateConfig(config).getOrElse { return Result.failure(it) }
        return client.fetchMetadata(valid)
    }

    override suspend fun uploadArchive(zipBytes: ByteArray): Result<RemoteBackupMeta> =
        uploadArchive(zipBytes, store.toWebDavConfig())

    suspend fun uploadArchive(zipBytes: ByteArray, config: WebDavConfig): Result<RemoteBackupMeta> {
        val valid = validateConfig(config).getOrElse { return Result.failure(it) }
        return client.upload(valid, zipBytes)
    }

    override suspend fun downloadArchive(): Result<ByteArray> =
        downloadArchive(store.toWebDavConfig())

    suspend fun downloadArchive(config: WebDavConfig): Result<ByteArray> {
        val valid = validateConfig(config).getOrElse { return Result.failure(it) }
        return client.download(valid)
    }

    private fun validateConfig(raw: WebDavConfig): Result<WebDavConfig> {
        if (raw.serverUrl.isBlank()) {
            return Result.failure(IllegalStateException("请先配置 WebDAV 服务器地址"))
        }
        val validated = WebDavUrlPolicy.validateServerUrl(raw.serverUrl)
            .getOrElse { return Result.failure(it) }
        if (validated.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP) {
            return Result.failure(IllegalArgumentException("非局域网地址必须使用 HTTPS，已禁止明文传输"))
        }
        val dir = WebDavUrlPolicy.normalizeRemoteDir(raw.remoteDir)
            .getOrElse { return Result.failure(it) }
        val fileName = WebDavUrlPolicy.normalizeFileName(raw.fileName)
            .getOrElse { return Result.failure(it) }
        return Result.success(raw.copy(serverUrl = validated.baseUrl, remoteDir = dir, fileName = fileName))
    }
}
