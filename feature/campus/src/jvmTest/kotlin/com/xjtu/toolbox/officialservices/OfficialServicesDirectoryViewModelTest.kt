package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OfficialServicesDirectoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test fun emptyRefreshKeepsCachedDirectory() {
        val source = FakeSource().apply {
            cached = DIRECTORY
            response = { EMPTY_DIRECTORY }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals("目录", vm.categories?.single()?.name)
        assertEquals("刷新失败：学校返回的服务列表为空", vm.toast)
        assertNull(vm.error)
        assertEquals(listOf(1L), source.fetches)
        assertEquals(emptyList<Pair<String?, String>>(), source.writes)
        assertFalse(vm.refreshing)
    }

    @Test fun accountChangeDiscardsNetworkResponse() {
        val source = FakeSource().apply {
            response = {
                snapshot = OfficialServicesAccountSnapshot(2, "B", "_B")
                DIRECTORY
            }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf(1L), source.fetches)
        assertEquals(emptyList<Pair<String?, String>>(), source.writes)
        assertNull(vm.categories)
        assertNull(vm.error)
        assertFalse(vm.refreshing)
    }

    @Test fun cacheReadDuringAccountChangeCannotPublishOldDirectory() {
        val source = FakeSource().apply {
            cached = DIRECTORY
            onRead = { snapshot = OfficialServicesAccountSnapshot(2, "B", "_B") }
            response = { EMPTY_DIRECTORY }
        }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        dispatcher.scheduler.runCurrent()

        assertEquals(listOf(2L), source.fetches)
        assertNull(vm.categories)
        assertNull(vm.toast)
        assertEquals("学校暂时没有返回任何服务，请稍后重试", vm.error)
    }

    @Test fun expiredWithoutCacheEmitsAuthEvent() = runTest(dispatcher) {
        val source = FakeSource().apply { response = { throw Expired() } }
        val vm = OfficialServicesDirectoryViewModel(source, dispatcher)
        assertEquals(Unit, vm.authExpired.first())
        assertEquals("登录已过期", vm.error)
        assertFalse(vm.refreshing)
    }

    private class FakeSource : OfficialServicesSource {
        var snapshot = OfficialServicesAccountSnapshot(1, "A", "_A")
        var cached: String? = null
        var onRead: () -> Unit = {}
        var response: () -> String = { DIRECTORY }
        val fetches = mutableListOf<Long>()
        val writes = mutableListOf<Pair<String?, String>>()

        override fun accountSnapshot() = snapshot

        override fun readCache(accountId: String?): String? {
            onRead()
            return cached
        }

        override fun writeCache(accountId: String?, raw: String) {
            writes += accountId to raw
        }

        override suspend fun fetchRaw(accountEpoch: Long): String {
            fetches += accountEpoch
            return response()
        }

        override fun <T> withAccountLock(block: () -> T): T = block()
    }

    private class Expired : RuntimeException("登录已过期"), SessionExpiredFailure

    private companion object {
        const val DIRECTORY =
            """{"code":0,"data":[{"label":"目录","services":[{"serviceName":"服务","serviceUrl":"https://example.test/"}]}]}"""
        const val EMPTY_DIRECTORY = """{"code":0,"data":[]}"""
    }
}
