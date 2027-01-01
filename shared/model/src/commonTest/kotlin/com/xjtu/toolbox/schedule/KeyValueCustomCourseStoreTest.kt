package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 桌面那份自建日程：读不全时不能拿空表把原文盖掉。 */
class KeyValueCustomCourseStoreTest {

    private class MapPrefs : KeyValueStore {
        val map = HashMap<String, Any>()
        override fun getString(key: String) = map[key] as? String
        override fun putString(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
        override fun getBoolean(key: String, default: Boolean) = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int) = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String) = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value }
        override fun remove(key: String) { map.remove(key) }
        override fun contains(key: String) = key in map
        override fun clear() = map.clear()
    }

    private fun course(name: String) = CustomCourse(
        accountId = "a", courseName = name, weekBits = "01", dayOfWeek = 1, startSection = 1, endSection = 2, termCode = "t",
    )

    @Test
    fun accountBoundStoreRejectsForeignReadsAndWrites() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs, ownerAccountId = "a")
        val own = course("mine")
        val id = store.insert(own)
        val foreign = own.copy(id = id, accountId = "b")
        assertFailsWith<IllegalArgumentException> { store.insert(foreign) }
        assertFailsWith<IllegalArgumentException> { store.saveTogether(listOf(foreign), emptyList()) }
        assertFailsWith<IllegalArgumentException> { store.delete(foreign) }
        assertFailsWith<IllegalArgumentException> { store.getAll("b") }
        assertEquals(listOf(own.copy(id = id)), store.getAll("a"))
    }

    @Test
    fun badRowIsSkippedOthersSurviveAndOriginalIsKept() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        store.insert(course("高数（假）"))
        val good = prefs.getString(KeyValueCustomCourseStore.KEY)!!
        val broken = good.removeSuffix("]") + ",{\"courseName\":42}]"
        prefs.putString(KeyValueCustomCourseStore.KEY, broken)

        assertEquals(listOf("高数（假）"), store.getByTerm("a", "t").map { it.courseName })
        store.insert(course("线代（假）"))

        assertEquals(listOf("高数（假）", "线代（假）"), store.getByTerm("a", "t").map { it.courseName })
        assertEquals(broken, prefs.getString(KeyValueCustomCourseStore.BROKEN_KEY), "读不全的原文要留一份")
    }

    @Test
    fun deletingAnAccountAlsoCleansTheKeptOriginal() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        store.insert(course("高数（假）"))
        store.insert(course("别人的（假）").copy(accountId = "b"))
        prefs.putString(KeyValueCustomCourseStore.KEY, prefs.getString(KeyValueCustomCourseStore.KEY)!!.removeSuffix("]") + ",{\"courseName\":42}]")

        store.deleteByAccount("a")

        val kept = prefs.getString(KeyValueCustomCourseStore.BROKEN_KEY)!!
        assertEquals(false, "高数（假）" in kept)
        assertEquals(true, "别人的（假）" in kept && "42" in kept, "别的账号的和认不出的要留着")
    }

    @Test
    fun wholeFileUnreadableIsBackedUpBeforeFirstWrite() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        prefs.putString(KeyValueCustomCourseStore.KEY, "{not json")

        store.insert(course("物理（假）"))

        assertEquals("{not json", prefs.getString(KeyValueCustomCourseStore.BROKEN_KEY))
        assertEquals(listOf("物理（假）"), store.getByTerm("a", "t").map { it.courseName })
    }

    @Test
    fun claimOnlyConfirmedUnassignedRowsAndKeepOtherFields() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        val id = store.insert(course("旧日程").copy(accountId = ""))
        store.insert(course("他人日程").copy(accountId = "other"))
        val key = KeyValueCustomCourseStore.KEY
        prefs.putString(key, prefs.getString(key)!!.replaceFirst("{", """{"future":42,"""))
        val expected = store.snapshotForAppend("")
        assertTrue(store.getByTerm("current", "t").isEmpty())
        val raw = prefs.getString(key)
        assertFailsWith<IllegalStateException> { store.claimUnassigned("current", expected) { false } }
        assertEquals(raw, prefs.getString(key))
        store.claimUnassigned("current", expected) { true }
        assertTrue(store.getByTerm("current", "t").single().id > id)
        assertEquals("他人日程", store.getByTerm("other", "t").single().courseName)
        assertTrue(store.getAll("").isEmpty())
        assertTrue(""""future":42""" in prefs.getString(key)!!)
        assertFailsWith<IllegalStateException> { store.claimUnassigned("other", expected) { true } }
    }

    @Test
    fun doNotClaimNewlyArrivedRowsOrOverwriteMalformedData() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        store.insert(course("旧一").copy(accountId = ""))
        val expected = store.snapshotForAppend("")
        store.insert(course("旧二").copy(accountId = ""))
        assertFailsWith<IllegalStateException> { store.claimUnassigned("current", expected) { true } }
        assertEquals(2, store.getAll("").size)
        prefs.putString(KeyValueCustomCourseStore.KEY, "[{}]")
        assertFailsWith<IllegalArgumentException> { store.claimUnassigned("current", expected) { true } }
        assertEquals("[{}]", prefs.getString(KeyValueCustomCourseStore.KEY))
    }

    @Test
    fun claimedRowsSurviveLegacyIdOnlyEditsAndDeletes() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        val first = store.insert(course("旧一").copy(accountId = ""))
        val other = store.insert(course("他人").copy(accountId = "other"))
        val second = store.insert(course("旧二").copy(accountId = "", termCode = "另一学期"))
        val current = store.insert(course("本人").copy(accountId = "current"))
        val expected = store.snapshotForAppend("")
        store.claimUnassigned("current", expected) { true }
        val claimed = store.snapshotForAppend("current")
        assertEquals(listOf(current + 1, current + 2, current), claimed.map { it.id })
        assertEquals(expected, claimed.take(2).mapIndexed { i, row -> row.copy(id = expected[i].id, accountId = "") })

        // 旧版标签页提交时重读当前数据，只看 ID，不知道归属已变化。
        val key = KeyValueCustomCourseStore.KEY
        val rows = AppJson.decodeFromString<List<CustomCourse>>(prefs.getString(key)!!)
        val staleWrite = rows.filterNot { it.id == first }.map { if (it.id == second) expected[1] else it }
        prefs.putString(key, AppJson.encodeToString(staleWrite))
        assertEquals(claimed, store.snapshotForAppend("current"))
        assertEquals(other, store.getAll("other").single().id)
        assertTrue(store.getAll("").isEmpty())
    }

    @Test
    fun claimNotifiesObserversWhenOnlyTheTimestampWriteFailed() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(object : KeyValueStore by prefs {
            override fun putStringDurably(key: String, value: String?) {
                prefs.putString(key, value)
                error("时间戳超配额")
            }
        })
        store.insert(course("旧日程").copy(accountId = ""))
        val observed = async(start = CoroutineStart.UNDISPATCHED) {
            store.observeByTerm("current", "t").first { it.isNotEmpty() }
        }
        store.claimUnassigned("current", store.snapshotForAppend("")) { true }
        assertEquals("旧日程", withTimeout(1000) { observed.await() }.single().courseName)
        assertTrue(store.getAll("").isEmpty())
    }

    @Test
    fun claimDoesNotHideRealWriteFailuresOrCancellation() = runTest {
        val prefs = MapPrefs()
        val backing = KeyValueCustomCourseStore(prefs)
        backing.insert(course("旧日程").copy(accountId = ""))
        val expected = backing.snapshotForAppend("")
        for (failure in listOf(IllegalStateException("主表超配额"), CancellationException("取消"))) {
            val store = KeyValueCustomCourseStore(object : KeyValueStore by prefs {
                override fun putStringDurably(key: String, value: String?) {
                    if (failure is CancellationException) prefs.putString(key, value)
                    throw failure
                }
            })
            assertEquals(failure, assertFailsWith<Exception> { store.claimUnassigned("current", expected) { true } })
            if (failure !is CancellationException) assertEquals(expected, store.snapshotForAppend(""))
        }
    }

    @Test
    fun assigningIdsRefusesToWrapAround() = runTest {
        val prefs = MapPrefs()
        val store = KeyValueCustomCourseStore(prefs)
        val rows = listOf(course("他人").copy(id = Long.MAX_VALUE), course("旧日程").copy(id = 1, accountId = ""))
        val key = KeyValueCustomCourseStore.KEY
        val raw = AppJson.encodeToString(rows)
        prefs.putString(key, raw)
        assertFailsWith<IllegalStateException> { store.claimUnassigned("current", store.snapshotForAppend("")) { true } }
        assertFailsWith<IllegalStateException> { store.insert(course("新增")) }
        assertFailsWith<IllegalStateException> { store.saveTogether(listOf(course("新增")), emptyList()) }
        assertEquals(raw, prefs.getString(key))
    }

    @Test
    fun reusedIdCannotBeEditedDeletedOrReplacedFromAnotherAccount() = runTest {
        val store = KeyValueCustomCourseStore(MapPrefs())
        val original = course("本人")
        val saved = original.copy(id = store.insert(original))
        val stale = saved.copy(accountId = "other", courseName = "别人的旧编辑器")
        store.update(stale)
        store.delete(stale)
        assertFailsWith<IllegalStateException> { store.saveTogether(listOf(stale), emptyList()) }
        assertFailsWith<IllegalStateException> { store.saveTogether(listOf(stale.copy(id = 0)), listOf(stale)) }
        assertEquals(listOf(saved), store.getAll("a"))
        assertTrue(store.getAll("other").isEmpty())
    }
}
