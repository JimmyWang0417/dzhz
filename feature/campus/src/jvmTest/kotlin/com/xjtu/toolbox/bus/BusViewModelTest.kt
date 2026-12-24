package com.xjtu.toolbox.bus

import androidx.lifecycle.viewModelScope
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
}
