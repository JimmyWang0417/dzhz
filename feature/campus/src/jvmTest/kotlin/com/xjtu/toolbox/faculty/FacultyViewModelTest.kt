package com.xjtu.toolbox.faculty

import androidx.lifecycle.viewModelScope
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** 教师检索：换了条件，旧条件的页晚到也不混进新结果、不改页码。 */
class FacultyViewModelTest {

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `旧条件的第二页在新查询之后才回来：丢掉，只留新结果`() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val source = FakeFacultySource()
        val vm = FacultyViewModel(source)
        try {
            advanceUntilIdle()
            assertEquals(listOf(1L, 2L), vm.members.map { it.teacherId })

            val oldPage2 = CompletableDeferred<Unit>()
            source.gates["" to 2] = oldPage2
            vm.loadMore()
            runCurrent()
            source.prefix = 100
            vm.changeName("张")
            advanceUntilIdle()
            oldPage2.complete(Unit)
            advanceUntilIdle()

            assertEquals(listOf(101L, 102L), vm.members.map { it.teacherId }, "旧条件的第二页不能混进来")
            assertFalse(vm.loadingMore)
            assertEquals(listOf("张" to 1), source.calls.filter { it.first == "张" })
        } finally {
            vm.viewModelScope.cancel()
        }
    }

    private class FakeFacultySource : FacultySource {
        @Volatile var prefix = 0L
        val gates = mutableMapOf<Pair<String, Int>, CompletableDeferred<Unit>>()
        val calls = mutableListOf<Pair<String, Int>>()

        override suspend fun search(query: FacultySearchQuery, page: Int): FacultySearchPage {
            calls += query.name to page
            gates[query.name to page]?.await()
            val base = prefix + (page - 1) * 2
            return FacultySearchPage(
                total = 6, totalPage = 3, pageIndex = page,
                members = listOf(FacultyMember(teacherId = base + 1, name = "教师${base + 1}（假）"), FacultyMember(teacherId = base + 2, name = "教师${base + 2}（假）")),
            )
        }

        override suspend fun filters(): FacultyFilters = FacultyFilters()

        override suspend fun homepage(member: FacultyMember): HomepageResult = error("不抓主页")
    }
}
