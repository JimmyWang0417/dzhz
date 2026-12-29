package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.core.net.webdav.UrlTransportPolicy
import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import com.xjtu.toolbox.core.net.webdav.WebDavUrlPolicy
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlinx.coroutines.CancellationException

/** WebDAV 连接配置与最近同步元数据；[toString] 会隐藏密码。 */
data class WebDavSyncRecord(
    val serverUrl: String = "",
    val remoteDir: String = DEFAULT_REMOTE_DIR,
    val username: String = "",
    val password: String = "",
    val lastUploadAtMs: Long = 0L,
    val lastUploadSizeBytes: Long = 0L,
    val lastDownloadAtMs: Long = 0L,
    val lastEtag: String = "",
) {
    override fun toString(): String = buildString {
        append("WebDavSyncRecord(serverUrl=").append(serverUrl)
        append(", remoteDir=").append(remoteDir)
        append(", username=").append(username)
        append(", password=").append(if (password.isEmpty()) "" else "***")
        append(", lastUploadAtMs=").append(lastUploadAtMs)
        append(", lastUploadSizeBytes=").append(lastUploadSizeBytes)
        append(", lastDownloadAtMs=").append(lastDownloadAtMs)
        append(", lastEtag=").append(lastEtag)
        append(')')
    }

    companion object {
        const val DEFAULT_REMOTE_DIR = "dzhz-backup"
        const val DEFAULT_FILE_NAME = WebDavUrlPolicy.DEFAULT_FILE_NAME
    }
}

/**
 * WebDAV 配置与凭据分仓存储。
 *
 * 调用方应分别传入非敏感配置仓与凭据仓（如 `ArchiveRegistry.WEBDAV_SYNC_STORE`
 * 与 `ArchiveRegistry.WEBDAV_CREDENTIALS_STORE`），确保凭据不会随常规配置导出。
 */
class WebDavSyncStore(
    private val configStore: KeyValueStore,
    private val credentialStore: KeyValueStore,
) {
    fun load(): WebDavSyncRecord = WebDavSyncRecord(
        serverUrl = configStore.getString(KEY_SERVER_URL).orEmpty(),
        remoteDir = configStore.getString(KEY_REMOTE_DIR) ?: WebDavSyncRecord.DEFAULT_REMOTE_DIR,
        username = credentialStore.getString(KEY_USERNAME).orEmpty(),
        password = credentialStore.getString(KEY_PASSWORD).orEmpty(),
        lastUploadAtMs = configStore.getString(KEY_LAST_UPLOAD_AT_MS)?.toLongOrNull() ?: 0L,
        lastUploadSizeBytes = configStore.getString(KEY_LAST_UPLOAD_SIZE_BYTES)?.toLongOrNull() ?: 0L,
        lastDownloadAtMs = configStore.getString(KEY_LAST_DOWNLOAD_AT_MS)?.toLongOrNull() ?: 0L,
        lastEtag = configStore.getString(KEY_LAST_ETAG).orEmpty(),
    )

    fun saveConfig(serverUrl: String, remoteDir: String, username: String, password: String) {
        val cleanUrl = serverUrl.trim()
        val cleanDir = remoteDir.trim()
        val cleanUser = username.trim()
        val previous = load()
        val prevUser = snapshotKey(credentialStore, KEY_USERNAME)
        val prevPass = snapshotKey(credentialStore, KEY_PASSWORD)
        val prevUrl = snapshotKey(configStore, KEY_SERVER_URL)
        val destinationChanged = previous.serverUrl != cleanUrl ||
            previous.remoteDir != cleanDir ||
            previous.username != cleanUser
        val passwordChanged = previous.password != password

        // 先写凭据仓：桌面端 SecretProtectionException 或持久化失败多发生在这一步。
        writeCredentials(cleanUser, password, prevUser)
        try {
            writeConfig(cleanUrl, cleanDir, prevUrl)
        } catch (e: Throwable) {
            restoreKey(credentialStore, KEY_PASSWORD, prevPass)
            restoreKey(credentialStore, KEY_USERNAME, prevUser)
            throw e
        }

        if (destinationChanged) {
            SYNC_META_KEYS.forEach { configStore.remove(it) }
            AUTO_SYNC_RESET_ON_DEST_CHANGE_KEYS.forEach { configStore.remove(it) }
        } else if (passwordChanged) {
            clearAutoSyncPauseIn(configStore)
        }
    }

    private fun writeCredentials(username: String, password: String, prevUser: Pair<Boolean, String?>) {
        var wroteUser = false
        try {
            credentialStore.putStringDurably(KEY_USERNAME, username)
            wroteUser = true
            credentialStore.putStringDurably(KEY_PASSWORD, password)
        } catch (e: Throwable) {
            if (wroteUser) restoreKey(credentialStore, KEY_USERNAME, prevUser)
            throw e
        }
    }

    private fun writeConfig(serverUrl: String, remoteDir: String, prevUrl: Pair<Boolean, String?>) {
        var wroteUrl = false
        try {
            configStore.putStringDurably(KEY_SERVER_URL, serverUrl)
            wroteUrl = true
            configStore.putStringDurably(KEY_REMOTE_DIR, remoteDir)
        } catch (e: Throwable) {
            if (wroteUrl) restoreKey(configStore, KEY_SERVER_URL, prevUrl)
            throw e
        }
    }

    private fun snapshotKey(store: KeyValueStore, key: String): Pair<Boolean, String?> =
        store.contains(key) to store.getString(key)

    private fun restoreKey(store: KeyValueStore, key: String, snap: Pair<Boolean, String?>) {
        runCatching {
            val previous = snap.second
            if (snap.first && previous != null) store.putStringDurably(key, previous) else store.remove(key)
        }
    }

    fun recordUpload(sizeBytes: Long, etag: String?, nowMs: Long) {
        configStore.putStringDurably(KEY_LAST_UPLOAD_AT_MS, nowMs.coerceAtLeast(0L).toString())
        configStore.putStringDurably(KEY_LAST_UPLOAD_SIZE_BYTES, sizeBytes.coerceAtLeast(0L).toString())
        configStore.putStringDurably(KEY_LAST_ETAG, etag.orEmpty().trim())
    }

    fun recordDownload(nowMs: Long) {
        configStore.putStringDurably(KEY_LAST_DOWNLOAD_AT_MS, nowMs.coerceAtLeast(0L).toString())
    }

    fun loadAutoSyncState(): AutoSyncState = loadAutoSyncStateFrom(configStore)

    fun saveAutoSyncOptions(options: SyncOptions) = saveAutoSyncOptionsTo(configStore, options)

    fun markConnectionTested(config: WebDavConfig) {
        val key = destinationKey(config.serverUrl, config.remoteDir, config.username)
        configStore.putStringDurably(KEY_AUTO_SYNC_TESTED_DEST, key)
        clearAutoSyncPauseIn(configStore)
    }

    fun isCurrentDestinationTested(): Boolean {
        val record = load()
        if (record.serverUrl.isBlank()) return false
        val tested = configStore.getString(KEY_AUTO_SYNC_TESTED_DEST).orEmpty()
        return tested.isNotEmpty() && tested == destinationKey(record.serverUrl, record.remoteDir, record.username)
    }

    fun recordAutoSyncOutcome(outcome: SyncOutcome, nowMs: Long) =
        recordAutoSyncOutcomeTo(configStore, outcome, nowMs)

    fun clearAutoSyncPause() = clearAutoSyncPauseIn(configStore)

    fun clear() {
        CONFIG_KEYS.forEach { configStore.remove(it) }
        CREDENTIAL_KEYS.forEach { credentialStore.remove(it) }
    }

    fun toWebDavConfig(): WebDavConfig {
        val record = load()
        return WebDavConfig(
            serverUrl = record.serverUrl,
            remoteDir = record.remoteDir,
            username = record.username,
            password = record.password,
            fileName = WebDavUrlPolicy.DEFAULT_FILE_NAME,
        )
    }

    fun isConfigured(): Boolean = load().serverUrl.isNotBlank()

    companion object {
        internal const val KEY_SERVER_URL = "server_url"
        internal const val KEY_REMOTE_DIR = "remote_dir"
        internal const val KEY_LAST_UPLOAD_AT_MS = "last_upload_at_ms"
        internal const val KEY_LAST_UPLOAD_SIZE_BYTES = "last_upload_size_bytes"
        internal const val KEY_LAST_DOWNLOAD_AT_MS = "last_download_at_ms"
        internal const val KEY_LAST_ETAG = "last_etag"
        internal const val KEY_USERNAME = "username"
        internal const val KEY_PASSWORD = "password"

        fun destinationKey(serverUrl: String, remoteDir: String, username: String): String =
            "${serverUrl.trim()}\n${remoteDir.trim()}\n${username.trim()}"

        private val SYNC_META_KEYS = listOf(
            KEY_LAST_UPLOAD_AT_MS,
            KEY_LAST_UPLOAD_SIZE_BYTES,
            KEY_LAST_DOWNLOAD_AT_MS,
            KEY_LAST_ETAG,
        )
        private val CONFIG_KEYS = listOf(KEY_SERVER_URL, KEY_REMOTE_DIR) + SYNC_META_KEYS + AUTO_SYNC_ALL_KEYS
        private val CREDENTIAL_KEYS = listOf(KEY_USERNAME, KEY_PASSWORD)
    }
}

internal fun isSameDestination(record: WebDavSyncRecord, target: WebDavConfig): Boolean =
    record.serverUrl == target.serverUrl &&
        record.remoteDir == target.remoteDir &&
        record.username == target.username

internal fun shouldForceSyncForDraft(
    requestedForce: Boolean,
    confirmedRecord: WebDavSyncRecord,
    hasPendingConfirm: Boolean,
    draftServerUrl: String,
    draftRemoteDir: String,
    draftUsername: String,
): Boolean {
    if (!requestedForce || !hasPendingConfirm) return false
    val (draftUrl, draftDir) = validateDraftConfig(draftServerUrl, draftRemoteDir).getOrNull() ?: return false
    val savedUrl = WebDavUrlPolicy.validateServerUrl(confirmedRecord.serverUrl).getOrNull()?.baseUrl
        ?: confirmedRecord.serverUrl.trim()
    val savedDir = WebDavUrlPolicy.normalizeRemoteDir(confirmedRecord.remoteDir).getOrNull()
        ?: confirmedRecord.remoteDir.trim()
    return savedUrl == draftUrl && savedDir == draftDir && confirmedRecord.username.trim() == draftUsername.trim()
}

internal fun formatRemoteDirForInput(remoteDir: String): String =
    remoteDir.ifEmpty { "/" }

internal fun validateDraftConfig(
    serverUrl: String,
    remoteDir: String,
): Result<Pair<String, String>> {
    val strings = SettingsStrings.current
    val cleanUrl = serverUrl.trim()
    if (cleanUrl.isEmpty()) return Result.failure(IllegalArgumentException(strings.webdavUrlFill))
    val validated = WebDavUrlPolicy.validateServerUrl(cleanUrl).getOrElse { return Result.failure(it) }
    if (validated.policy == UrlTransportPolicy.INSECURE_PUBLIC_HTTP) {
        return Result.failure(IllegalArgumentException(strings.webdavUrlPublicHttpInput))
    }
    val rawDir = remoteDir.trim().ifEmpty { WebDavSyncRecord.DEFAULT_REMOTE_DIR }
    val cleanDir = WebDavUrlPolicy.normalizeRemoteDir(rawDir).getOrElse { return Result.failure(it) }
    return Result.success(validated.baseUrl to cleanDir)
}

internal fun saveValidatedConfig(
    store: WebDavSyncStore,
    serverUrl: String,
    remoteDir: String,
    username: String,
    password: String,
): Result<Pair<String, String>> {
    val (baseUrl, cleanDir) = validateDraftConfig(serverUrl, remoteDir).getOrElse { return Result.failure(it) }
    return runCatching {
        store.saveConfig(baseUrl, cleanDir, username, password)
        baseUrl to cleanDir
    }.onFailure {
        if (it is CancellationException) throw it
    }
}

internal data class UrlPolicyState(
    val blank: Boolean,
    val valid: Boolean,
    val policy: UrlTransportPolicy?,
    val error: String?,
)

internal fun evaluateServerUrl(raw: String): UrlPolicyState {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return UrlPolicyState(blank = true, valid = false, policy = null, error = null)
    return WebDavUrlPolicy.validateServerUrl(trimmed).fold(
        onSuccess = { UrlPolicyState(blank = false, valid = true, policy = it.policy, error = null) },
        onFailure = { UrlPolicyState(blank = false, valid = false, policy = null, error = it.message) },
    )
}
