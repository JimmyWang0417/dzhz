package com.xjtu.toolbox.media

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ReplayDownloadPathTest {
    @Test fun onlyReplayFilesInsideTheConfiguredRootCanBeRemoved() {
        val root = Files.createTempDirectory("replay-root-").toFile()
        assertTrue(ownsReplayDownload(root, File(root, "lecture.mp4").path))
        assertTrue(ownsReplayDownload(root, File(root, "class/lecture.mp4").path))
        assertFalse(ownsReplayDownload(root, File(root, "../lecture.mp4").path))
        assertFalse(ownsReplayDownload(root, File(root, "a/b/lecture.mp4").path))
        assertFalse(ownsReplayDownload(root, File(root, "class/lecture.txt").path))
        assertFalse(ownsReplayDownload(root, File(root.parentFile, "other/lecture.mp4").path))
    }
}
