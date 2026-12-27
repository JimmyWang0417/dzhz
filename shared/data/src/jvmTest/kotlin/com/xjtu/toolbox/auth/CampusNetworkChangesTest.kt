package com.xjtu.toolbox.auth

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CampusNetworkChangesTest {
    @Test
    fun `连续回调从最后一次开始计时，双向切网只更新路径变化的站点`() = runTest {
        val lock = Mutex()
        var probes = 0
        var onCampus = false
        var viaVpn = false
        val routes = mutableListOf<Boolean>()
        val changes = CampusNetworkChanges(this, lock, probe = {
            probes++
            onCampus
        }, apply = { verdict ->
            assertTrue(lock.isLocked)
            if (followsChangedRoute(LoginType.ATTENDANCE, false, viaVpn, verdict)) {
                viaVpn = !verdict
                routes += viaVpn
            }
        }, debounceMs = 500L)

        changes.changed(true) { true }
        advanceTimeBy(350)
        changes.changed(true) { true }
        advanceTimeBy(499)
        assertEquals(0, probes)
        advanceUntilIdle()
        assertEquals(1, probes)
        assertEquals(listOf(true), routes)

        changes.changed(true) { true }
        advanceUntilIdle()
        assertEquals(listOf(true), routes)
        onCampus = true
        changes.changed(true) { true }
        advanceUntilIdle()
        assertEquals(listOf(true, false), routes)
    }

    @Test
    fun `已切为手动时不探测，等待提交期间切号则丢弃结果`() = runTest {
        val lock = Mutex()
        var probes = 0
        var current = true
        var applied = false
        val changes = CampusNetworkChanges(this, lock, probe = {
            probes++
            false
        }, apply = { applied = true })
        changes.changed(true) { current }
        current = false
        advanceUntilIdle()
        assertEquals(0, probes)

        current = true
        changes.changed(true) { current }
        lock.lock()
        try {
            advanceTimeBy(501)
            assertEquals(1, probes)
            current = false
        } finally {
            lock.unlock()
        }
        advanceUntilIdle()
        assertFalse(applied)
    }

    @Test
    fun `站点登录长期占锁时不再应用旧判定`() = runTest {
        val lock = Mutex(locked = true)
        var applied = false
        val changes = CampusNetworkChanges(this, lock, probe = { true }, apply = { applied = true })
        changes.changed(true) { true }
        advanceUntilIdle()
        lock.unlock()
        advanceUntilIdle()
        assertFalse(applied)
    }

    @Test
    fun `普通请求在换网前开始的探测不能覆盖新网络结果`() = runTest {
        var cached: Boolean? = null
        val changes = CampusNetworkChanges(this, Mutex(), probe = { true }, apply = { cached = it })
        val old = changes.revision()
        changes.changed(true) { true }
        advanceUntilIdle()
        changes.commit(old) { cached = false }
        assertEquals(true, cached)
        changes.commit(changes.revision()) { cached = false }
        assertEquals(false, cached)
    }

    @Test
    fun `断网使已发出的请求失效，重连后只接受新网络的结论`() = runTest {
        val late = CompletableDeferred<Boolean>()
        var probes = 0
        val results = mutableListOf<Boolean>()
        val changes = CampusNetworkChanges(this, Mutex(), probe = {
            if (++probes == 1) withContext(NonCancellable) { late.await() } else true
        }, apply = { results += it })
        changes.changed(true) { true }
        advanceUntilIdle()
        changes.changed(false) { true }
        advanceUntilIdle()
        late.complete(false)
        runCurrent()
        assertEquals(1, probes)
        assertTrue(results.isEmpty())
        changes.changed(true) { true }
        advanceUntilIdle()
        assertEquals(listOf(true), results)
    }

    @Test
    fun `探测失败或超时不盲切也不阻断下一次回调`() = runTest {
        var probes = 0
        val results = mutableListOf<Boolean>()
        val changes = CampusNetworkChanges(this, Mutex(), probe = {
            when (++probes) {
                1 -> error("网络不可用")
                2 -> withTimeoutOrNull(10) {
                    delay(20)
                    false
                }
                else -> true
            }
        }, apply = { results += it })
        repeat(3) {
            changes.changed(true) { true }
            advanceUntilIdle()
        }
        assertEquals(3, probes)
        assertEquals(listOf(true), results)
    }

    @Test
    fun `全站开关只扩展默认直连站点，固定网关站点不换路`() {
        assertFalse(followsChangedRoute(LoginType.LMS, false, viaVpn = false, onCampus = false))
        assertTrue(followsChangedRoute(LoginType.LMS, true, viaVpn = false, onCampus = false))
        for (site in listOf(LoginType.LIBRARY, LoginType.VENUE)) {
            assertFalse(followsChangedRoute(site, true, viaVpn = true, onCampus = true))
        }
    }

    @Test
    fun directoryProbeDoesNotReplaceSwitchHint() {
        val cache = CampusVerdicts()
        val hint = CampusVerdict(false, 100, 1)
        val directory = CampusVerdict(true, 101, 1)
        cache.switched(hint)
        cache.probed(hint, null)
        assertEquals(hint, cache.read(true))
        cache.probed(null, directory)
        cache.failed(viaVpn = false)
        assertEquals(hint, cache.read(true))
        cache.failed(viaVpn = true)
        assertEquals(null, cache.read(true))
        assertEquals(directory, cache.read(false))
    }

    @Test
    fun staleDirectoryAndFailedLoginCannotRestoreDiscardedVerdicts() {
        val cache = CampusVerdicts()
        val hint = CampusVerdict(true, 100, 1)
        cache.switched(hint)
        cache.probed(null, CampusVerdict(false, 99, 0))
        assertEquals(hint, cache.read(false))
        cache.failed(viaVpn = false)
        assertEquals(null, cache.read(false))
        assertEquals(null, cache.read(true))
        cache.switched(hint)
        cache.clear()
        assertEquals(null, cache.read(true))
    }
}
