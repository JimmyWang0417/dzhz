package com.xjtu.toolbox.sports

import android.app.Application
import android.os.Looper
import android.webkit.CookieManager
import com.xjtu.toolbox.browser.browserRequiresConfirmedStorage
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.util.WebViewClearBarrier
import com.xjtu.toolbox.util.WebViewCleanupUnsupportedException
import com.xjtu.toolbox.util.WebViewStorageGuard
import com.xjtu.toolbox.util.clearWebViewBrowsingData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
@OptIn(ExperimentalCoroutinesApi::class)
class SportsWebStorageTest {
    @Test fun ordinaryFirstUseDoesNotStartCleanupButStrictFirstUseAlwaysDoes() = runBlocking {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-first-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier(timeoutMillis = 20) { callbacks.add(it) },
            browserWaitMillis = 10)
        assertFalse(guard.awaitReady(requireConfirmed = false))
        assertTrue(callbacks.isEmpty())
        // A prior process may have failed to persist required=true over an older false marker.
        prefs.edit().putBoolean("required", false).commit()
        assertNotNull(runCatching { guard.awaitReady() }.exceptionOrNull())
        assertEquals(1, callbacks.size)
        assertNotNull(runCatching { guard.awaitReady(requireConfirmed = false) }.exceptionOrNull())
        assertNotNull(runCatching { guard.awaitReady() }.exceptionOrNull())
        assertEquals(1, callbacks.size)
        callbacks.single()(Result.success(Unit))
        assertTrue(guard.awaitReady())
        assertTrue(guard.awaitReady(requireConfirmed = false))
    }

    @Test fun ordinaryAdmissionKeepsOneTimeoutBudgetAcrossQueuedCleanups() =
        assertQueuedCleanupsKeepOneBudget(requireConfirmed = false)

    @Test fun strictAdmissionKeepsOneTimeoutBudgetAcrossQueuedCleanups() =
        assertQueuedCleanupsKeepOneBudget(requireConfirmed = true)

    private fun assertQueuedCleanupsKeepOneBudget(requireConfirmed: Boolean) = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-budget-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val barrier = WebViewClearBarrier { callbacks.add(it) }
        val guard = WebViewStorageGuard(prefs, barrier)
        val budget = if (requireConfirmed) 15_000L else 1_500L
        guard.clear()
        val admission = async { runCatching { guard.awaitReady(requireConfirmed) } }
        runCurrent()
        advanceTimeBy(budget * 2 / 3)
        guard.clear()
        callbacks[0](Result.success(Unit))
        runCurrent()
        assertEquals(2, callbacks.size)
        advanceTimeBy(budget / 3)
        runCurrent()
        assertTrue("Queued cleanup must not extend the caller's timeout", admission.isCompleted)
        val result = admission.await()
        assertTrue(result.exceptionOrNull() is IllegalStateException)
        assertTrue(result.exceptionOrNull()?.message.orEmpty().contains("超时"))
        assertTrue(barrier.isClearing)
        assertTrue(prefs.getBoolean("required", false))
        assertEquals(2, callbacks.size)
        callbacks[1](Result.success(Unit))
        assertTrue(guard.awaitReady(requireConfirmed))
    }

    @Test fun restartCannotSilentlyTrustAMissingOrPreviouslyCompletedMarker() = runBlocking {
        for (previouslyCompleted in listOf(false, true)) {
            val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
                "webview-restart-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
            if (previouslyCompleted) prefs.edit().putBoolean("required", false).commit()
            val failing = object : android.content.SharedPreferences by prefs {
                override fun edit(): android.content.SharedPreferences.Editor =
                    throw IllegalStateException("synthetic persistence failure")
            }
            val lostCallbacks = mutableListOf<(Result<Unit>) -> Unit>()
            WebViewStorageGuard(failing, WebViewClearBarrier { lostCallbacks.add(it) }).clear()
            assertEquals(1, lostCallbacks.size)
            assertEquals(previouslyCompleted, prefs.contains("required"))
            assertFalse(prefs.getBoolean("required", false))

            val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
            val resumed = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
            repeat(2) { assertFalse(resumed.awaitReady(requireConfirmed = false)) }
            assertTrue(callbacks.isEmpty())
            val strictAdmission = async {
                resumed.awaitReady(browserRequiresConfirmedStorage(
                    "https://example.org/", hasAccountSession = true,
                ))
            }
            kotlinx.coroutines.yield()
            assertEquals(1, callbacks.size)
            assertFalse(strictAdmission.isCompleted)
            callbacks.single()(Result.success(Unit))
            assertTrue(strictAdmission.await())
            assertTrue(resumed.awaitReady(requireConfirmed = false))
        }
    }

    /** 每「重启」一次就是一个新的守卫 + 新的屏障，共用同一份落盘标记。 */
    private class Restarts(name: String) {
        val prefs: android.content.SharedPreferences = org.robolectric.RuntimeEnvironment.getApplication()
            .getSharedPreferences("$name-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        var cleanups = 0
        fun start(store: android.content.SharedPreferences = prefs, owner: () -> String?) = WebViewStorageGuard(
            store, WebViewClearBarrier { complete -> cleanups++; complete(Result.success(Unit)) }, currentOwner = owner)
    }

    @Test fun restartKeepsWebDataOfTheSameAccountOnly() = runBlocking {
        val app = Restarts("webview-owner")
        assertTrue(app.start { "alice" }.awaitReady())
        assertEquals("第一次没有归属记录，先清", 1, app.cleanups)
        // 同一个人冷启动：缓存和网页登录都留着，普通网页也不再提示未确认
        assertTrue(app.start { "alice" }.awaitReady())
        assertTrue(app.start { "alice" }.awaitReady(requireConfirmed = false))
        assertEquals(1, app.cleanups)
        // 换了人（哪怕切号时没走到清理）：必须清，之后归新账号
        assertTrue(app.start { "bob" }.awaitReady())
        assertEquals(2, app.cleanups)
        assertTrue(app.start { "bob" }.awaitReady())
        assertEquals(2, app.cleanups)
        assertTrue(app.start { "alice" }.awaitReady())
        assertEquals(3, app.cleanups)
        // 说不清是谁就不认旧数据
        assertTrue(app.start { null }.awaitReady())
        assertEquals(4, app.cleanups)
    }

    @Test fun identityChangeInvalidatesOwnershipEvenWhenReturningToTheSameAccount() = runBlocking {
        val app = Restarts("webview-owner-switch")
        var owner = "alice"
        val guard = app.start { owner }
        assertTrue(guard.awaitReady())
        guard.clear() // 切号先清
        assertFalse(app.prefs.contains(WebViewStorageGuard.KEY_OWNER))
        owner = "bob"
        assertTrue(guard.awaitReady())
        assertEquals(2, app.cleanups)
        assertEquals("bob", app.prefs.getString(WebViewStorageGuard.KEY_OWNER, null))
        // 同一进程里身份变了却没人调 clear，也不能接着用
        owner = "alice"
        assertTrue(guard.awaitReady())
        assertEquals(3, app.cleanups)
    }

    @Test fun ownershipThatCannotBeSavedOnlyCostsAnotherCleanup() = runBlocking {
        val app = Restarts("webview-owner-unsaved")
        val readOnlyOwner = object : android.content.SharedPreferences by app.prefs {
            override fun edit(): android.content.SharedPreferences.Editor {
                val delegate = app.prefs.edit()
                return object : android.content.SharedPreferences.Editor by delegate {
                    override fun putString(key: String?, value: String?): android.content.SharedPreferences.Editor =
                        throw IllegalStateException("synthetic persistence failure")
                }
            }
        }
        val guard = app.start(readOnlyOwner) { "alice" }
        repeat(2) { assertTrue(guard.awaitReady()) }
        assertEquals("本进程内仍认得", 1, app.cleanups)
        assertTrue(app.start { "alice" }.awaitReady())
        assertEquals(2, app.cleanups)
    }

    @Test fun unfinishedCleanupOutranksOwnership() = runBlocking {
        val app = Restarts("webview-owner-unfinished")
        assertTrue(app.start { "alice" }.awaitReady())
        app.prefs.edit().putBoolean("required", true).commit()
        assertTrue(app.start { "alice" }.awaitReady())
        assertEquals(2, app.cleanups)
    }

    @Test fun ordinaryPageCannotLoadBeforeLateAndQueuedDeletionsFinish() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-admission-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val cookies = CookieManager.getInstance()
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
        guard.clear()
        guard.clear()
        var pageLoads = 0
        val admission = async {
            runCatching {
                guard.awaitReady(requireConfirmed = false)
                pageLoads++
                cookies.setCookie("https://example.org/", "synthetic=new-session; Path=/; Secure")
            }
        }
        runCurrent()
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(admission.await().isFailure)
        assertEquals(0, pageLoads)
        assertNull(cookies.getCookie("https://example.org/"))
        assertEquals(1, callbacks.size)
        callbacks[0](Result.success(Unit))
        assertEquals(2, callbacks.size)
        val retry = async { runCatching { guard.awaitReady(requireConfirmed = false) } }
        runCurrent()
        advanceTimeBy(1_500)
        runCurrent()
        assertTrue(retry.await().isFailure)
        assertEquals(0, pageLoads)
        callbacks[1](Result.success(Unit))
        assertTrue(guard.awaitReady(requireConfirmed = false))
        cookies.setCookie("https://example.org/", "synthetic=new-session; Path=/; Secure")
        assertEquals("synthetic=new-session", cookies.getCookie("https://example.org/"))
        assertEquals(2, callbacks.size)
    }

    @Test fun failedMarkerPersistenceDoesNotThrowDuringIdentityChangesAndStrictAdmissionStaysBlocked() = runBlocking {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-marker-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        var persist = false
        val failing = object : android.content.SharedPreferences by prefs {
            override fun edit(): android.content.SharedPreferences.Editor {
                val editor = prefs.edit()
                return object : android.content.SharedPreferences.Editor by editor {
                    override fun putBoolean(key: String?, value: Boolean): android.content.SharedPreferences.Editor {
                        editor.putBoolean(key, value)
                        return this
                    }
                    override fun commit(): Boolean = if (persist) editor.commit() else false
                }
            }
        }
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(failing, WebViewClearBarrier(timeoutMillis = 20) { callbacks.add(it) },
            browserWaitMillis = 10)
        guard.clear()
        assertEquals(1, callbacks.size)
        callbacks[0](Result.success(Unit))
        assertNotNull(runCatching { guard.awaitReady(requireConfirmed = false) }.exceptionOrNull())
        assertNotNull(runCatching { guard.awaitReady() }.exceptionOrNull())
        assertEquals(2, callbacks.size)
        persist = true
        callbacks[1](Result.success(Unit))
        assertTrue(guard.awaitReady())
        assertFalse(prefs.getBoolean("required", true))
    }

    @Test fun allSportsBrowserLaunchesRequireConfirmedStorageIncludingDeferredDestinations() {
        val module = "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/fitness/homepage/apply.html"
        assertTrue(browserRequiresConfirmedStorage(module))
        assertTrue(browserRequiresConfirmedStorage("", module))
        assertTrue(browserRequiresConfirmedStorage("https://login.xjtu.edu.cn/", module))
        assertFalse(browserRequiresConfirmedStorage("https://example.org/"))
        assertFalse(browserRequiresConfirmedStorage(module.replace(".cn/", ".cn.evil.example/")))
        assertFalse(browserRequiresConfirmedStorage(""))

        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-sports-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })
        guard.clear()
        assertFalse(runBlocking { guard.awaitReady(browserRequiresConfirmedStorage("https://example.org/")) })
        // 旧版 WebView 不支持 DELETE_BROWSING_DATA 时，降级返回 false 放行而非抛异常阻断页面
        assertFalse(runBlocking { guard.awaitReady(browserRequiresConfirmedStorage("", module)) })
    }

    private fun until(check: () -> Boolean) {
        repeat(500) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return
            Thread.sleep(5)
        }
        assertTrue(check())
    }

    @Test fun cookieDeletionAloneDoesNotReleaseTheBarrierAndQueuedClearsAreSerialized() {
        val cookies = CookieManager.getInstance()
        cookies.setCookie(SPORTS_RUN_WEB_ORIGIN, "synthetic=old-account; Path=/; Secure")
        val storageCallbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val barrier = WebViewClearBarrier { complete ->
            cookies.removeAllCookies { storageCallbacks.add(complete) }
        }
        barrier.clear()
        barrier.clear()
        var ready = false
        val job = CoroutineScope(Dispatchers.Main).launch { barrier.awaitReady(); ready = true }
        try {
            until { storageCallbacks.size == 1 }
            assertNull(cookies.getCookie(SPORTS_RUN_WEB_ORIGIN))
            assertTrue(barrier.isClearing)
            assertFalse(ready)
            storageCallbacks[0](Result.success(Unit))
            until { storageCallbacks.size == 2 }
            assertFalse(ready)
            storageCallbacks[1](Result.success(Unit))
            until { ready }
            assertFalse(barrier.isClearing)
        } finally { job.cancel() }
    }

    @Test fun retryCreatesAFreshClearAndWaitsForItsSuccessfulCompletion() {
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val barrier = WebViewClearBarrier { callbacks.add(it) }
        barrier.clear()
        callbacks.single()(Result.failure(IllegalStateException("synthetic deletion failure")))
        var ready = false
        val job = CoroutineScope(Dispatchers.Main).launch { barrier.awaitReady(); ready = true }
        try {
            until { callbacks.size == 2 }
            assertFalse(ready)
            assertTrue(barrier.isClearing)
            callbacks[1](Result.success(Unit))
            until { ready }
        } finally { job.cancel() }
    }

    @Test fun aMissingCallbackTimesOutWithoutOverlappingDeletionAndCanFinishLater() = runBlocking {
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val barrier = WebViewClearBarrier(timeoutMillis = 30) { callbacks.add(it) }
        barrier.clear()
        barrier.clear()
        val error = runCatching { barrier.awaitReady() }.exceptionOrNull()
        assertTrue(error is IllegalStateException)
        assertTrue(error?.message.orEmpty().contains("超时"))
        assertEquals(1, callbacks.size)
        assertTrue(barrier.isClearing)
        callbacks[0](Result.success(Unit))
        assertEquals(2, callbacks.size)
        callbacks[1](Result.success(Unit))
        barrier.awaitReady()
        assertFalse(barrier.isClearing)
    }

    @Test fun interruptedCleanupIsRequiredAgainInANewProcessGuard() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-guard-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val lostCallbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val lostGuard = WebViewStorageGuard(prefs, WebViewClearBarrier { lostCallbacks.add(it) })
        lostGuard.clear()
        assertTrue(prefs.getBoolean("required", false))
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val resumed = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
        var ready = false
        val job = CoroutineScope(Dispatchers.Main).launch { resumed.awaitReady(); ready = true }
        try {
            until { callbacks.size == 1 }
            assertFalse(ready)
            callbacks[0](Result.success(Unit))
            until { ready }
            assertFalse(prefs.getBoolean("required", true))
        } finally { job.cancel() }
    }

    @Test fun onlyTheLatestAcknowledgedCleanupCanClearDurableIntent() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-guard-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
        guard.clear()
        guard.clear()
        callbacks[0](Result.success(Unit))
        assertTrue(prefs.getBoolean("required", false))
        callbacks[1](Result.failure(IllegalStateException("synthetic storage failure")))
        assertTrue(prefs.getBoolean("required", false))
        var ready = false
        val job = CoroutineScope(Dispatchers.Main).launch { guard.awaitReady(); ready = true }
        try {
            until { callbacks.size == 3 }
            assertFalse(ready)
            callbacks[2](Result.success(Unit))
            until { ready }
            assertFalse(prefs.getBoolean("required", true))
        } finally { job.cancel() }
    }

    @Test fun completedFailureIsRetriedButUnsupportedProvidersCanUseGeneralBrowserFallback() {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-guard-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
        guard.clear()
        callbacks[0](Result.failure(IllegalStateException("synthetic transient failure")))
        var ready = false
        val retry = CoroutineScope(Dispatchers.Main).launch { guard.awaitReady(); ready = true }
        try {
            until { callbacks.size == 2 }
            callbacks[1](Result.success(Unit))
            until { ready }
        } finally { retry.cancel() }

        val unsupported = WebViewStorageGuard(prefs, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })
        unsupported.clear()
        assertFalse(runBlocking { unsupported.awaitReady(requireConfirmed = false) })
        assertFalse(runBlocking { unsupported.awaitReady() })
        assertTrue(prefs.getBoolean("required", false))
    }

    @Test fun legacyAdmissionRequiresCompletedCookieClearAndNoAccountTransition() = runTest {
        val prefs = Restarts("webview-legacy-owner").prefs
        var owner = "alice"
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) }, currentOwner = { owner })
        val attempt = async { guard.awaitReady() }
        runCurrent()
        assertFalse(guard.legacyCleanupFor(owner))
        callbacks.single()(Result.failure(WebViewCleanupUnsupportedException("legacy")))
        assertFalse(attempt.await())
        assertTrue(guard.legacyCleanupFor(owner))
        assertFalse(guard.legacyCleanupFor("bob"))
        guard.markAccountTransition()
        owner = "bob"
        assertFalse(guard.legacyCleanupFor(owner))
        val restarted = WebViewStorageGuard(prefs, WebViewClearBarrier {
            it(Result.failure(WebViewCleanupUnsupportedException("legacy")))
        }, currentOwner = { owner })
        assertFalse(restarted.awaitReady())
        assertFalse(restarted.legacyCleanupFor(owner))
        val recovered = async { guard.awaitReady(retryUnsupported = true) }
        runCurrent()
        assertEquals(2, callbacks.size)
        assertFalse(recovered.isCompleted)
        callbacks.last()(Result.success(Unit))
        assertTrue(recovered.await())
        assertFalse(guard.legacyCleanupFor(owner))
    }

    @Test fun previousOwnerMismatchBlocksLegacyAdmissionEvenAfterRestart() = runTest {
        val app = Restarts("webview-legacy-mismatch")
        assertTrue(app.start { "alice" }.awaitReady())
        val guard = WebViewStorageGuard(app.prefs, WebViewClearBarrier {
            it(Result.failure(WebViewCleanupUnsupportedException("legacy")))
        }, currentOwner = { "bob" })
        assertFalse(guard.awaitReady())
        assertFalse(guard.legacyCleanupFor("bob"))
    }

    @Test fun unsupportedWebViewRunsLegacyCleanupAndAdmitsSessionPagesAfterCookiesClear() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-legacy-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val cookieCallbacks = mutableListOf<(Boolean) -> Unit>()
        var flushed = 0
        var legacyDeletes = 0
        val barrier = WebViewClearBarrier { complete ->
            clearWebViewBrowsingData(
                removeAllCookies = { cb -> cookieCallbacks.add(cb) },
                flushCookies = { flushed++ },
                supportsDeleteBrowsingData = { false },
                deleteAllDataLegacy = { legacyDeletes++ },
                complete = complete,
            )
        }
        val guard = WebViewStorageGuard(prefs, barrier)

        // 网站导航虽然是校外地址，登录后打开时仍带校园账号会话（#1075）。
        val firstLoad = async {
            guard.awaitReady(browserRequiresConfirmedStorage(AppServices.XJTU_LINKS.url, hasAccountSession = true))
        }
        runCurrent()
        assertEquals(1, cookieCallbacks.size)
        assertFalse("Cookie 清理完成前不应放行", firstLoad.isCompleted)
        cookieCallbacks[0](true)
        runCurrent()
        assertFalse(firstLoad.await())
        assertEquals(1, flushed)
        assertEquals(1, legacyDeletes)

        // 后续再次打开校内网页直接降级放行，不重复阻塞或卡死
        assertFalse(guard.awaitReady(browserRequiresConfirmedStorage("https://jwxt.xjtu.edu.cn/")))
        assertEquals(1, cookieCallbacks.size)

        // 切号再次触发 clear() 时，仍会执行新一轮 Cookie 与旧版 WebStorage 清理，且等待 Cookie 清理完成
        guard.clear()
        val afterSwitch = async {
            guard.awaitReady(browserRequiresConfirmedStorage("https://m-class.xjtu.edu.cn/"))
        }
        runCurrent()
        assertEquals(2, cookieCallbacks.size)
        assertFalse(afterSwitch.isCompleted)
        cookieCallbacks[1](true)
        runCurrent()
        assertFalse(afterSwitch.await())
        assertEquals(2, flushed)
        assertEquals(2, legacyDeletes)
    }

    @Test fun unsupportedFailureOnOlderCleanupWaitsForQueuedNewerCleanupBeforeDowngrading() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-legacy-race-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val cookieCallbacks = mutableListOf<(Boolean) -> Unit>()
        var flushed = 0
        var legacyDeletes = 0
        val barrier = WebViewClearBarrier { complete ->
            clearWebViewBrowsingData(
                removeAllCookies = { cb -> cookieCallbacks.add(cb) },
                flushCookies = { flushed++ },
                supportsDeleteBrowsingData = { false },
                deleteAllDataLegacy = { legacyDeletes++ },
                complete = complete,
            )
        }
        val guard = WebViewStorageGuard(prefs, barrier)

        // 先排队两次清理：A 与 B
        guard.clear()
        guard.clear()
        val admission = async {
            guard.awaitReady(browserRequiresConfirmedStorage("https://m-class.xjtu.edu.cn/"))
        }
        runCurrent()
        assertEquals(1, cookieCallbacks.size)
        assertFalse(admission.isCompleted)

        // A 因不支持 DELETE_BROWSING_DATA 结束时，B 仍在等待 Cookie 回调，此时不得提前降级放行
        cookieCallbacks[0](true)
        runCurrent()
        assertEquals(2, cookieCallbacks.size)
        assertFalse("仍有更新的清理排队时，不应因旧清理的降级异常提前放行", admission.isCompleted)

        // 等到 B 的 Cookie 与旧版存储清理完成后才降级放行
        cookieCallbacks[1](true)
        runCurrent()
        assertFalse(admission.await())
        assertEquals(2, flushed)
        assertEquals(2, legacyDeletes)
    }

    @Test fun legacyWebViewSilencesSingleAccountWarningUntilAccountTransitionOrMultiAccount() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-noise-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })

        // 单账号从未切号/登出/删号：不弹干扰横幅，但仍照常降级清理并返回 false
        assertFalse(guard.awaitReady(requireConfirmed = true))
        assertNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))

        // 切号后在同一清理轮次只提示一次
        guard.markAccountTransition()
        guard.clear()
        assertFalse(guard.awaitReady(requireConfirmed = true))
        assertNotNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))
        assertNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))

        // 再次触发清理（例如又切号）会重置本轮提示
        guard.clear()
        assertFalse(guard.awaitReady(requireConfirmed = true))
        assertNotNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))
        assertNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))
    }

    @Test fun legacyWebViewWarnsOnceWhenMultipleAccountsExistEvenWithoutSwitchMarker() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-multi-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })
        assertFalse(guard.awaitReady(requireConfirmed = true))
        assertNotNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = true))
        assertNull(guard.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = true))
    }

    @Test fun confirmedCleanupClearsAccountSwitchedMarkerDurably() = runTest {
        val prefs = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-confirm-clear-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        val callbacks = mutableListOf<(Result<Unit>) -> Unit>()
        val guard = WebViewStorageGuard(prefs, WebViewClearBarrier { callbacks.add(it) })
        guard.markAccountTransition()
        assertTrue(prefs.getBoolean(WebViewStorageGuard.KEY_ACCOUNT_SWITCHED, false))
        guard.clear()
        callbacks.single()(Result.success(Unit))
        assertTrue(guard.awaitReady(requireConfirmed = true))
        assertFalse(prefs.getBoolean(WebViewStorageGuard.KEY_ACCOUNT_SWITCHED, true))
    }

    @Test fun clearRetriesPersistingAccountSwitchedMarkerAfterFailedCommit() = runTest {
        val backing = org.robolectric.RuntimeEnvironment.getApplication().getSharedPreferences(
            "webview-retry-switched-${java.util.UUID.randomUUID()}", android.content.Context.MODE_PRIVATE)
        var failNextCommit = true
        val flakyPrefs = object : android.content.SharedPreferences by backing {
            override fun edit(): android.content.SharedPreferences.Editor {
                val delegate = backing.edit()
                return object : android.content.SharedPreferences.Editor by delegate {
                    override fun putBoolean(key: String?, value: Boolean): android.content.SharedPreferences.Editor {
                        delegate.putBoolean(key, value)
                        return this
                    }
                    override fun commit(): Boolean {
                        if (failNextCommit) {
                            failNextCommit = false
                            return false
                        }
                        return delegate.commit()
                    }
                }
            }
        }
        val guard = WebViewStorageGuard(flakyPrefs, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })
        guard.markAccountTransition()
        assertFalse(backing.getBoolean(WebViewStorageGuard.KEY_ACCOUNT_SWITCHED, false))

        guard.clear()
        assertTrue(backing.getBoolean(WebViewStorageGuard.KEY_ACCOUNT_SWITCHED, false))

        val restarted = WebViewStorageGuard(backing, WebViewClearBarrier { complete ->
            complete(Result.failure(WebViewCleanupUnsupportedException("synthetic unsupported WebView")))
        })
        assertFalse(restarted.awaitReady(requireConfirmed = true))
        assertNotNull(restarted.unconfirmedWarning(requireConfirmed = true, hasMultipleAccounts = false))
    }
}
