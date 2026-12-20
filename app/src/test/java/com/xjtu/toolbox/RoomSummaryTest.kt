package com.xjtu.toolbox

import android.app.Application
import androidx.room.Room
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfEntity
import com.xjtu.toolbox.schedule.CustomCourseEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RoomSummaryTest {
    @Test fun customCourseQueriesIsolateAccountsAndTerms() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
        try {
            val dao = db.customCourseDao()
            val course = CustomCourseEntity(accountId = "A", courseName = "示例", weekBits = "1", dayOfWeek = 1,
                startSection = 1, endSection = 2, termCode = "T1")
            assertFalse(dao.existsByAccount("A"))
            dao.insert(course)
            dao.insert(course.copy(termCode = "T2"))
            dao.insert(course.copy(accountId = "B"))
            assertTrue(dao.existsByAccount("A"))
            assertEquals(1, dao.countByTerm("A", "T1"))
            assertEquals(0, dao.countByTerm("A", "T3"))
            dao.deleteByAccount("A")
            assertFalse(dao.existsByAccount("A"))
            assertTrue(dao.existsByAccount("B"))
        } finally {
            db.close()
        }
    }

    @Test fun shelfSummaryPreservesStableOrderAndCountsBeyondFour() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java).build()
        try {
            val dao = db.jiaocai1ShelfDao()
            assertTrue(dao.homePreview().isEmpty())
            val dates = listOf(1L to 1L, 0L to 9L, 8L to 9L, 9L to 2L, 8L to 9L, 10L to 0L)
            dates.forEachIndexed { index, (read, added) ->
                dao.upsert(Jiaocai1ShelfEntity("$index", "书$index", "", "", 42, index, read, added))
            }
            val old = dao.observeAll().first().sortedByDescending { maxOf(it.lastReadAt, it.addedAt) }
            val preview = dao.homePreview()
            assertEquals(old.take(4).map { it.title }, preview.map { it.title })
            assertEquals(listOf(5, 3, 2, 4), preview.map { it.lastReadIndex })
            assertTrue(preview.all { it.bookCount == 6 && it.totalPages == 42 })
        } finally {
            db.close()
        }
    }
}
