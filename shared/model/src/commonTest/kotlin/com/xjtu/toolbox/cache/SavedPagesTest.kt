package com.xjtu.toolbox.cache

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SavedPagesTest {
    private class Memory(var failing: Boolean = false) : ScheduleCacheStore {
        val values = HashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { check(!failing) { "空间满了" }; values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (values.containsKey(key)) 5_000L else null
    }

    @Test fun readsBackWithItsTime() = runTest {
        val pages = SavedPages(Memory(), now = { 100_000L })
        assertNull(pages.read<List<String>>("a"))
        pages.write("a", listOf("高等数学"))
        val saved = pages.read<List<String>>("a")!!
        assertEquals(listOf("高等数学"), saved.value); assertEquals(95_000L, saved.at)
    }

    /** 数据格式改过的旧存档、写不进去，都不能让页面出错。 */
    @Test fun brokenOrFullStorageIsHarmless() = runTest {
        val store = Memory()
        val pages = SavedPages(store)
        store.values["page_a"] = "{\"旧格式\":1}"
        assertNull(pages.read<List<String>>("a"))
        store.failing = true
        pages.write("b", listOf("x"))
        assertNull(pages.read<List<String>>("b"))
    }

    @Test fun demoDataIsNeverSaved() {
        SavedPagesHost.open = { Memory() }
        try { assertNull(savedPages(object : DemoData {})) } finally { SavedPagesHost.open = null }
        assertNull(savedPages("没接缓存的端"))
    }

    /** 进场动画没走完先不给内容；没有存过的不用等。 */
    @Test fun waitsForThePageToSettle() = runTest {
        val settled = kotlinx.coroutines.CompletableDeferred<Unit>()
        SavedPagesHost.awaitSettled = { settled.await() }
        try {
            val pages = SavedPages(Memory())
            assertNull(pages.read<List<String>>("a"))
            pages.write("a", listOf("x"))
            val reading = async { pages.read<List<String>>("a") }
            kotlinx.coroutines.delay(500)
            assertEquals(false, reading.isCompleted)
            settled.complete(Unit)
            assertEquals(listOf("x"), reading.await()?.value)
        } finally { SavedPagesHost.awaitSettled = {} }
    }

    @Test fun subtitleSaysHowOldItIs() {
        val at = 1_766_629_380_000L
        val day = campusDateTimeOf(at).date
        assertEquals("秋季学期", savedSubtitle(null, updating = true, normal = "秋季学期"))
        assertEquals("秋季学期", savedSubtitle(at, updating = true, normal = "秋季学期"), "正在更新时副标题不变")
        assertNull(savedSubtitle(at, updating = true))
        assertEquals(true, savedAtText(at, day).startsWith("今天 "))
        assertEquals("${day.monthNumber} 月 ${day.dayOfMonth} 日", savedAtText(at, kotlinx.datetime.LocalDate(2030, 1, 1)))
        assertEquals(true, savedSubtitle(at, updating = false, normal = "秋季学期")!!.let { it.startsWith("秋季学期 · ") && it.endsWith("没能更新") })
    }
}
