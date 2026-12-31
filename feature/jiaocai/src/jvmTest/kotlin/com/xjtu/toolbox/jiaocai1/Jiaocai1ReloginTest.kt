package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** 全文库登录失效时留在原页：能重登就接着取，不能就在这一栏说明原因（#1478）。 */
class Jiaocai1ReloginTest {
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `重登成功后分类目录照常出来`() {
        val source = ExpiringSource()
        val vm = Jiaocai1ViewModel(source, EmptyShelf)
        vm.relogin = { source.expired = false; true }

        vm.loadCategories()

        assertEquals(listOf("T"), vm.categoryRoots.map { it.id })
        assertNull(vm.categoryError)
    }

    @Test
    fun `重登不成时显示原因，点重试才再登一次`() {
        val source = ExpiringSource()
        val vm = Jiaocai1ViewModel(source, EmptyShelf)
        var logins = 0
        vm.relogin = { logins++; false }

        vm.loadCategories()
        assertNotNull(vm.categoryError)
        assertFalse(vm.categoryLoading)
        assertEquals(1, logins)

        vm.reloadCategories()
        assertEquals(2, logins)
    }

    @Test
    fun `检索时重登后仍失效，只显示原因不再重登`() {
        val source = ExpiringSource()
        val vm = Jiaocai1ViewModel(source, EmptyShelf)
        var logins = 0
        vm.relogin = { logins++; true }
        vm.keyword = "数学"

        vm.search(1)

        assertEquals(1, logins)
        assertNotNull(vm.error)
        assertFalse(vm.loading)
    }

    private class Expired : RuntimeException("登录态已失效"), SessionExpiredFailure

    private class ExpiringSource : Jiaocai1Source {
        var expired = true

        override suspend fun classifyTree(): List<Jiaocai1Category> =
            if (expired) throw Expired() else listOf(Jiaocai1Category(id = "T", name = "工业技术"))

        override suspend fun search(keyword: String, field: Jiaocai1SearchField, cls: String, page: Int): Jiaocai1SearchResult =
            if (expired) throw Expired() else Jiaocai1SearchResult()

        override suspend fun openBook(ssno: String): Jiaocai1BookHandle? = null
        override suspend fun pageBytes(handle: Jiaocai1BookHandle, page: Jiaocai1Page): ByteArray? = null
        override suspend fun coverBytes(url: String): ByteArray? = null
        override fun prefetchWindow(handle: Jiaocai1BookHandle, center: Int) = Unit
        override suspend fun evictBook(ssno: String) = Unit
        override fun closePages() = Unit
    }

    private object EmptyShelf : Jiaocai1ShelfStore {
        override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> = flowOf(emptyList())
        override suspend fun get(ssno: String): Jiaocai1ShelfRecord? = null
        override suspend fun upsert(row: Jiaocai1ShelfRecord) = Unit
        override suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int) = Unit
        override suspend fun delete(ssno: String) = Unit
        override fun saveProgressOnLeave(ssno: String, index: Int, at: Long, totalPages: Int) = Unit
    }
}
