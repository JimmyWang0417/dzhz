package com.xjtu.toolbox.archive

import android.app.Application
import androidx.room.Room
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.jiaocai1.Jiaocai1ShelfEntity
import com.xjtu.toolbox.schedule.CustomCourseEntity
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Room 行族在并发新增、修改与显式删除下的事务差量语义验证。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class AppRoomRowsConcurrencyTest {

    private fun withDb(block: suspend (AppDatabase, AppRoomRows, AppArchiveImportTarget) -> Unit) = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val filesRoot = Files.createTempDirectory("xjtu-room-rows").toFile()
        try {
            val room = AppRoomRows(db = db, accountIdsOf = { listOf("A") })
            val target = AppArchiveImportTarget(
                prefsOf = { error("not used") },
                storeBackend = object : ArchiveStoreBackend {
                    override fun storeNames(): List<String> = emptyList()
                    override fun readStore(rawName: String): StoreSnapshot? = null
                },
                files = AndroidArchiveFileWriter(filesRoot, null, room),
                rows = room,
            )
            block(db, room, target)
        } finally {
            db.close()
            filesRoot.deleteRecursively()
        }
    }

    private fun course(name: String, createdAt: Long, accountId: String = "A") = CustomCourseEntity(
        accountId = accountId,
        courseName = name,
        weekBits = "1",
        dayOfWeek = 1,
        startSection = 1,
        endSection = 2,
        termCode = "2026-2027-1",
        createdAt = createdAt,
    )

    @Test
    fun mirrorFillsLegacyMinutesOnTheOriginalRoomRowAndCanUndo() = withDb { db, room, _ ->
        val dao = db.customCourseDao()
        val legacy = course("预约", 10L)
        val id = dao.insert(legacy)
        val precise = legacy.copy(id = 123L, startMinuteOfDay = 480, endMinuteOfDay = 490)
        val family = ArchiveRowFamilies.Family.CUSTOM_COURSES
        val content = RoomArchiveFamilies.customCoursesFile(listOf(precise)).content
        val plan = checkNotNull(ArchiveRowFamilies.planRows(family, room.read(family.relPath), content, mirror = true))
        assertEquals(1, plan.replace.size)
        val undo = room.writeRows(family.relPath, plan.add, plan.replace)
        assertEquals(precise.copy(id = id), dao.getAll("A").single())
        assertTrue(room.undoRows(family.relPath, undo))
        assertEquals(legacy.copy(id = id), dao.getAll("A").single())
    }

    @Test
    fun customCoursesPreservesConcurrentAdditionsAndAppliesExplicitDeletions() = withDb { db, _, target ->
        val dao = db.customCourseDao()
        val a = course("A", 1L)
        val d = course("D", 2L)
        val b = course("B", 3L)
        val c = course("C", 4L)
        dao.insert(a)
        dao.insert(d)

        // 1) readFile 读到 [A, D]；并发新增 B；同步显式删 D 并新增 C。
        val before = target.readFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL)!!
        dao.insert(b)
        val incoming = RoomArchiveFamilies.customCoursesFile(listOf(a, c)).content
        assertTrue(target.applyRowFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL, incoming))
        assertTrue(before.contains("\"D\""))
        assertEquals(setOf("A", "B", "C"), dao.getAll("A").map { it.courseName }.toSet())

        // 2) readFile 读到 [A, B, C]；并发新增 E；同步 deleteRowFile 仅删除事务前快照中的 A/B/C。
        val e = course("E", 5L)
        target.readFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL)
        dao.insert(e)
        assertTrue(target.deleteRowFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL))
        assertEquals(setOf("E"), dao.getAll("A").map { it.courseName }.toSet())
    }

    @Test
    fun customCoursesPreservesConcurrentAdditionWhenPreSnapshotWasEmpty() = withDb { db, _, target ->
        val dao = db.customCourseDao()
        val b = course("B", 10L)
        val remote = course("Remote", 20L)

        // 空表时 readFile 返回 null，并发插入 B 后再 applyRowFile([Remote]) 仍应保留 B。
        assertEquals(null, target.readFile("", RoomArchiveFamilies.CUSTOM_COURSES_REL))
        dao.insert(b)
        assertTrue(
            target.applyRowFile(
                "",
                RoomArchiveFamilies.CUSTOM_COURSES_REL,
                RoomArchiveFamilies.customCoursesFile(listOf(remote)).content,
            ),
        )
        assertEquals(setOf("B", "Remote"), dao.getAll("A").map { it.courseName }.toSet())
    }

    @Test
    fun jiaocaiShelfPreservesConcurrentAdditionsAndUntouchedEditsWhileDeletingSnapshotRemovals() = withDb { db, room, target ->
        val dao = db.jiaocai1ShelfDao()
        val s1 = Jiaocai1ShelfEntity("S-1", "Book1", "a", "", 100, lastReadIndex = 1, lastReadAt = 10L, addedAt = 1L)
        val sDel = Jiaocai1ShelfEntity("S-del", "Del", "a", "", 50, lastReadIndex = 0, lastReadAt = 5L, addedAt = 2L)
        val s2 = Jiaocai1ShelfEntity("S-2", "Concurrent", "b", "", 80, lastReadIndex = 2, lastReadAt = 20L, addedAt = 3L)
        val s3 = Jiaocai1ShelfEntity("S-3", "Remote", "c", "", 60, lastReadIndex = 0, lastReadAt = 30L, addedAt = 4L)
        dao.upsert(s1)
        dao.upsert(sDel)

        target.readFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL)
        // 并发新增 S-2，并并发更新未被同步改动的 S-1。
        dao.upsert(s2)
        dao.upsert(s1.copy(lastReadIndex = 7, lastReadAt = 70L))

        val incoming = RoomArchiveFamilies.jiaocaiShelfFile(listOf(s1, s3)).content
        assertTrue(target.applyRowFile("", RoomArchiveFamilies.JIAOCAI_SHELF_REL, incoming))
        val rows = dao.observeAll().first().associateBy { it.ssno }
        assertEquals(setOf("S-1", "S-2", "S-3"), rows.keys)
        assertEquals(7, rows.getValue("S-1").lastReadIndex)

        // 直接调用（无 readFile 事务前快照，用于回滚）保持整表替换语义。
        assertTrue(room.applyRowFile(RoomArchiveFamilies.JIAOCAI_SHELF_REL, RoomArchiveFamilies.jiaocaiShelfFile(listOf(s1)).content))
        assertEquals(setOf("S-1"), dao.observeAll().first().map { it.ssno }.toSet())
    }
}
