package com.xjtu.toolbox.media

import android.app.Application
import androidx.room.Room
import com.xjtu.toolbox.data.AppDatabase
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DownloadRoomTest {
    @Test fun pathCheckTracksRemainingRows() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao = db.downloadTaskDao()
            val store = AppDownloadTaskStore(dao)
            val row = DownloadTaskEntity(
                activityId = 1, courseName = "课程", activityTitle = "回放", cameraType = "encoder",
                videoUrl = "example", audioSource = "both", filePath = "a'b.mp4", fileSize = 10,
                downloadedSize = 10, status = "completed", createTime = 1, completeTime = 2, errorMessage = null,
            )
            val first = dao.insert(row)
            val second = dao.insert(row.copy(createTime = 3, status = "paused"))
            assertTrue(store.existsByFilePath(row.filePath))
            assertFalse(store.existsByFilePath("other"))
            assertEquals(listOf(second, first), store.getAll().map { it.id })
            assertEquals(1, store.getCompletedCount())
            assertEquals(1, store.getActiveCount())
            store.deleteById(first)
            assertNull(store.getById(first))
            assertEquals(second, store.getById(second)?.id)
            assertTrue(store.existsByFilePath(row.filePath))
            store.deleteById(second)
            assertFalse(store.existsByFilePath(row.filePath))
        } finally {
            db.close()
        }
    }
}
