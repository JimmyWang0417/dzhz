package com.xjtu.toolbox.archive

import com.xjtu.toolbox.archive.sync.SyncBaseline
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FileSyncBaselineStorageTest {
    @Test
    fun `基线文件损坏时按没有基线处理，之后能重新保存`() {
        val root = createTempDirectory("xjtu-sync-baseline").toFile()
        try {
            val file = root.resolve("sync_baseline.json")
            val storage = FileSyncBaselineStorage(file)
            val baseline = SyncBaseline(rev = 3L, localAccountIds = listOf("2210000001"))
            storage.save("dest", baseline)
            assertEquals(baseline, storage.load("dest"))

            file.writeText(file.readText().dropLast(5))
            assertNull(storage.load("dest"))
            storage.save("dest", baseline)
            assertEquals(baseline, storage.load("dest"))
        } finally {
            root.deleteRecursively()
        }
    }
}
