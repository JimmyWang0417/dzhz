package com.xjtu.toolbox.archive.sync

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SyncSnapshotPruneTest {
    @Test
    fun managedSnapshotPathsOnly() {
        assertTrue(SyncRemoteOps.isManagedSnapshotPath(SyncPaths.sharedSnapshotPath(3, "abc12345")))
        assertTrue(SyncRemoteOps.isManagedSnapshotPath(SyncPaths.sharedSnapshotPath(3, "abc12345", "ABCDEF0123")))
        assertFalse(SyncRemoteOps.isManagedSnapshotPath(SyncPaths.LEGACY_ARCHIVE_FILE))
        assertFalse(SyncRemoteOps.isManagedSnapshotPath(SyncPaths.STATE_FILE))
        assertFalse(SyncRemoteOps.isManagedSnapshotPath(SyncPaths.blobPath("a".repeat(64))))
        assertFalse(SyncRemoteOps.isManagedSnapshotPath("shared/../dzhz-archive.zip"))
        assertFalse(SyncRemoteOps.isManagedSnapshotPath("shared/snapshot-1-dev/../../x.zip"))
    }
}
