package com.xjtu.toolbox.archive.remote

import com.xjtu.toolbox.core.net.webdav.WebDavConfig
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WebDavRemoteStateTest {

    @Test
    fun `previewGuard cancels stale job and rejects stale token`() {
        val guard = PreviewGuard()
        val firstToken = guard.token
        val firstJob = Job()
        guard.mirrorJob = firstJob
        assertTrue(guard.isCurrent(firstToken))

        val secondToken = guard.advanceAndCancel()
        assertNotEquals(firstToken, secondToken)
        assertTrue(firstJob.isCancelled)
        assertFalse(guard.isCurrent(firstToken))
        assertTrue(guard.isCurrent(secondToken))

        val secondJob = Job()
        guard.mirrorJob = secondJob
        guard.clearJobIfCurrent(firstToken)
        assertSame(secondJob, guard.mirrorJob)

        guard.clearJobIfCurrent(secondToken)
        assertEquals(null, guard.mirrorJob)
        assertFalse(secondJob.isCancelled)
    }

    @Test
    fun `formatRemoteDirForInput maps root empty string to slash`() {
        assertEquals("/", formatRemoteDirForInput(""))
        assertEquals("dzhz-backup", formatRemoteDirForInput("dzhz-backup"))
        assertEquals("nested/dir", formatRemoteDirForInput("nested/dir"))
    }

    @Test
    fun `isSameDestination compares url dir and username only`() {
        val record = WebDavSyncRecord(
            serverUrl = "https://dav.example.com",
            remoteDir = "",
            username = "alice",
            password = "old",
        )
        val same = WebDavConfig(
            serverUrl = "https://dav.example.com",
            remoteDir = "",
            username = "alice",
            password = "new",
            fileName = "other.zip",
        )
        assertTrue(isSameDestination(record, same))
        assertFalse(isSameDestination(record, same.copy(serverUrl = "https://other.example.com")))
        assertFalse(isSameDestination(record, same.copy(remoteDir = "dzhz-backup")))
        assertFalse(isSameDestination(record, same.copy(username = "bob")))
    }

    @Test
    fun `formatRemoteMeta distinguishes auto-created backup dir`() {
        val missingRootDir = com.xjtu.toolbox.core.net.webdav.RemoteBackupMeta(
            exists = false,
            fileName = "dzhz-archive.zip",
            dirExists = false,
        )
        assertEquals("连接成功，主目录可用；首次上传时将自动创建备份目录", formatRemoteMeta(missingRootDir))
        assertEquals("连接成功，远端目录尚未存在备份文件", formatRemoteMeta(missingRootDir.copy(dirExists = true)))
    }

    @Test
    fun `previewBackupFileUrl resolves default subdir and explicit root`() {
        assertEquals(
            "https://dav.jianguoyun.com/dav/dzhz-backup/dzhz-archive.zip",
            previewBackupFileUrl("https://dav.jianguoyun.com/dav/", "").getOrThrow(),
        )
        assertEquals(
            "https://dav.jianguoyun.com/dav/dzhz-archive.zip",
            previewBackupFileUrl("https://dav.jianguoyun.com/dav", "/").getOrThrow(),
        )
        assertTrue(previewBackupFileUrl("https://dav.jianguoyun.com/dav", "../bad").isFailure)
    }
}
