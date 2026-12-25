package com.xjtu.toolbox.bus

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.delay
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.cache.SavedPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class BusViewModelTest {
    /** 没有校车的那天下拉刷新，界面靠「空列表」和「还没拉到」的区别决定要不要退回骨架屏。 */
    @Test
    fun aDayWithoutBusesIsNotTheSameAsNotLoadedYet() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val vm = BusViewModel(object : BusSource { override suspend fun runs(date: LocalDate) = emptyList<BusRun>() })
        try {
            assertNull(vm.runs)
            runCurrent()
            assertEquals(emptyList(), vm.runs)

            vm.load()
            assertTrue(vm.isLoading)
            assertEquals(emptyList(), vm.runs)
            runCurrent()

            vm.selectDate(vm.date.plus(1, DateTimeUnit.DAY))
            assertNull(vm.runs)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 第二次打开先出上次的班次；座位数是旧的，不能显示，等查到了再说。没更新成功也不把班次收走。 */
    @Test
    fun savedRunsShowWithoutTheirSeats() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pages = SavedPages(MemoryCache(), dispatcher = StandardTestDispatcher(testScheduler))
        val run = BusRun("创新港线", "08:00", "创新港班车", 45, 40, "陕A", "兴庆", "创新港", listOf(BusStop("北门")))
        var fail = false
        val source = object : BusSource {
            override suspend fun runs(date: LocalDate): List<BusRun> { delay(1_000); if (fail) error("断网"); return listOf(run) }
        }
        val first = BusViewModel(source, pages = pages)
        val second: BusViewModel
        try {
            advanceUntilIdle()
            assertEquals(5, first.runs!!.single().seatsLeft)
            fail = true
            second = BusViewModel(source, pages = pages)
            runCurrent()
            assertEquals("08:00", second.runs!!.single().time)
            assertEquals(0, second.runs!!.single().seats); assertTrue(second.savedAt != null && second.isLoading)
            advanceUntilIdle()
            assertEquals(1, second.runs!!.size); assertTrue(second.savedAt != null && !second.isLoading)
            fail = false; second.load(); advanceUntilIdle()
            assertNull(second.savedAt); assertEquals(5, second.runs!!.single().seatsLeft)
            second.viewModelScope.cancel()
        } finally {
            first.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    /** 存过「那天没有校车」也算数；刷新一天不动另一天的时间；换到没有这个分类的一天，筛选跟着放开。 */
    @Test
    fun savedDaysAreIndependent() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val pages = SavedPages(MemoryCache(), dispatcher = StandardTestDispatcher(testScheduler))
        fun run(category: String) = BusRun("$category 线", "08:00", category, 45, 40, "陕A", "兴庆", "创新港", listOf(BusStop("北门")))
        var fail = false
        lateinit var today: LocalDate
        val source = object : BusSource {
            override suspend fun runs(date: LocalDate): List<BusRun> {
                if (fail) error("断网")
                return when (date) { today -> listOf(run("甲"), run("乙")); today.plus(1, DateTimeUnit.DAY) -> listOf(run("丙")); else -> emptyList() }
            }
        }
        today = com.xjtu.toolbox.util.todayOnCampus()
        val vm = BusViewModel(source, today, pages)
        try {
            advanceUntilIdle()
            vm.dates.drop(1).forEach { vm.selectDate(it); advanceUntilIdle() }
            vm.selectDate(today); advanceUntilIdle()
            vm.category = "甲"
            fail = true
            vm.selectDate(vm.dates[1]); advanceUntilIdle()
            val tomorrow = vm.savedAt
            assertEquals(listOf("丙"), vm.shown.map { it.category })
            vm.selectDate(vm.dates[2]); advanceUntilIdle()
            assertEquals(emptyList(), vm.runs); assertTrue(vm.savedAt != null)
            Thread.sleep(20)
            fail = false; vm.selectDate(today); advanceUntilIdle()
            fail = true; vm.selectDate(vm.dates[1]); advanceUntilIdle()
            assertEquals(tomorrow, vm.savedAt)
        } finally {
            vm.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    private class MemoryCache : ScheduleCacheStore {
        private val values = HashMap<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = if (values.containsKey(key)) 60_000L else null
    }
}
