package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ImportResult

/** 各端接入远端备份设置入口时提供的宿主能力。 */
interface RemoteBackupHost {
    val store: WebDavSyncStore
    val channel: RemoteBackupChannel
        get() = WebDavBackupChannel(store)
    val platformNotice: String?
    val persistCredentialsSupported: Boolean

    suspend fun exportArchiveZip(): Result<ByteArray>
    suspend fun planRemoteZip(zipBytes: ByteArray, mode: ArchiveImportMode): ArchivePlanOutcome
    suspend fun applyRemotePlan(plan: ArchiveImportPlan): ImportResult
    fun discardRemotePreview() {}
}
