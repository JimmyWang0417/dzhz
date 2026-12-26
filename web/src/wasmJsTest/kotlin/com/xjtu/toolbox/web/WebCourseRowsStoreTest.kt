package com.xjtu.toolbox.web

import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.CustomCourse
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.util.AppJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class WebCourseRowsStoreTest {
    private val key = KeyValueCustomCourseStore.KEY
    private val raw = keyValueStore("test-web-course-upgrade")
    private fun courses(store: KeyValueStore = raw) = KeyValueCustomCourseStore(WebCourseRowsStore(store))
    private fun course(name: String) = CustomCourse(
        accountId = "", courseName = name, termCode = "term", weekBits = "10",
        dayOfWeek = 1, startSection = 1, endSection = 2,
    )

    @Test
    fun legacyDeleteCannotReachClaimedRowsEvenIfADeletedIdWasReused() = runTest {
        raw.clear()
        try {
            val legacy = KeyValueCustomCourseStore(raw)
            legacy.insert(course("保留"))
            val stale = course("已删除").copy(id = legacy.insert(course("已删除")))
            val oldSnapshot = raw.getString(key)
            legacy.delete(stale)
            val pending = courses().snapshotForAppend("")
            assertEquals(listOf("保留"), pending.map { it.courseName })
            courses().claimUnassigned("alice", pending) { true }
            val claimed = courses().getAll("alice").single()
            assertEquals(stale.id, claimed.id, "旧页仍在编辑的已删除编号被复用")
            assertNull(raw.getString(key))

            // 旧版 delete 会重读自己的键，再按编号过滤后写回，无需并发即可触发原问题。
            val rows = raw.getString(key)?.let { AppJson.decodeFromString<List<CustomCourse>>(it) }.orEmpty()
            raw.putString(key, AppJson.encodeToString(rows.filterNot { it.id == stale.id }))
            assertEquals(listOf(claimed), courses().getAll("alice"))

            // 即使旧页把整份旧快照写回，也不能重领，存档导出和删除同样只认新表。
            raw.putString(key, oldSnapshot)
            assertTrue(courses().snapshotForAppend("").isEmpty())
            assertFailsWith<IllegalStateException> { courses().claimUnassigned("bob", pending) { true } }
            val target = WebArchiveImportTarget(storeOf = { raw })
            val path = ArchiveRowFamilies.CUSTOM_COURSES_REL
            assertEquals(AppJson.encodeToString(listOf(claimed)), target.readFile("", path))
            assertTrue(target.deleteRowFile("", path))
            assertNull(target.readFile("", path))
            assertTrue(courses().getAll("alice").isEmpty())
            assertTrue(courses().snapshotForAppend("").isEmpty())
        } finally {
            raw.clear()
        }
    }

    @Test
    fun failedFirstWriteKeepsLegacyRowsAndRetryCommitsOnlyOnce() = runTest {
        raw.clear()
        try {
            val legacy = KeyValueCustomCourseStore(raw)
            legacy.insert(course("待认领"))
            legacy.insert(course("另一账号").copy(accountId = "bob"))
            val original = raw.getString(key)
            val pending = courses().snapshotForAppend("")
            val noWrite = object : KeyValueStore by raw {
                override fun putStringDurably(key: String, value: String?) = Unit
            }
            assertFailsWith<IllegalStateException> { courses(noWrite).claimUnassigned("alice", pending) { true } }
            assertEquals(original, raw.getString(key))
            var commit = false
            val faulty = object : KeyValueStore by raw {
                override fun putStringDurably(key: String, value: String?) {
                    if (commit) raw.putString(key, value)
                    error(if (commit) "时间戳失败" else "主表写入失败")
                }
                override fun remove(key: String) = error("旧副本清理失败")
            }
            assertFailsWith<IllegalStateException> { courses(faulty).claimUnassigned("alice", pending) { true } }
            assertEquals(original, raw.getString(key))
            assertEquals(pending, courses().snapshotForAppend(""))
            commit = true
            courses(faulty).claimUnassigned("alice", pending) { true }
            assertEquals(original, raw.getString(key), "清理失败时旧副本仍在")
            assertTrue(courses().snapshotForAppend("").isEmpty())
            assertEquals("待认领", courses().getAll("alice").single().courseName)
            assertEquals("另一账号", courses().getAll("bob").single().courseName)
        } finally {
            raw.clear()
        }
    }
}
