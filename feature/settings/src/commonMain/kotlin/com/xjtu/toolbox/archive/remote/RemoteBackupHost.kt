package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ArchiveRegistry.DeviceFormFactor
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.sync.SyncOptions
import com.xjtu.toolbox.archive.sync.SyncOutcome
import com.xjtu.toolbox.archive.sync.SyncProfileRef
import com.xjtu.toolbox.archive.sync.SyncTrigger
import com.xjtu.toolbox.archive.sync.UnifiedSyncEngine

/** 代理模式（如 serve Web）下由服务端执行同步与配置持久化的操作接口。 */
interface RemoteProxySyncActions {
    val hasSavedPassword: Boolean
    val configRevision: Int
    suspend fun saveConfig(
        serverUrl: String?,
        remoteDir: String?,
        username: String?,
        password: String?,
        keepPassword: Boolean,
        options: SyncOptions?,
    ): Result<Unit>
    suspend fun clearConfig(): Result<Unit>
    suspend fun runSync(trigger: SyncTrigger, force: Boolean = false): Result<SyncOutcome>
    suspend fun undoLastSync(): Result<String>
    suspend fun listProfiles(): Result<Map<String, SyncProfileRef>>
    suspend fun copyProfileLayoutFrom(slot: DeviceFormFactor): Result<String>
}

/** 各端接入远端备份设置入口时提供的宿主能力。 */
interface RemoteBackupHost {
    val store: WebDavSyncStore
    val channel: RemoteBackupChannel
        get() = WebDavBackupChannel(store)
    val platformNotice: String?
    val persistCredentialsSupported: Boolean
    val syncEngine: UnifiedSyncEngine? get() = null
    val formFactor: DeviceFormFactor get() = DeviceFormFactor.DESKTOP_WEB
    val supportsWifiOnlyConstraint: Boolean get() = false
    val supportsSessionSyncToggle: Boolean get() = true
    val proxySyncActions: RemoteProxySyncActions? get() = null

    suspend fun exportArchiveZip(): Result<ByteArray>
    suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome
    suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult
    fun discardRemotePreview() {}
    fun onAutoSyncConfigChanged(options: SyncOptions) {}

    /** 用户主动撤销上次自动同步 / 复制布局成功后调用：本地可同步数据已变，宿主可据此标脏自动同步。 */
    fun onUserLocalDataChanged() {}
}
