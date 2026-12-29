package com.xjtu.toolbox.home

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.nav.AppRoute
import java.io.File
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

class HomeStatsSummaryTest {
    @Test
    fun degreeProgressIsReadBackFromPushedSummary() {
        assertTrue(AppRoute.DegreeProgress.id in HomeStats.PUSHED_KEYS)
    }

    @Test
    fun creditsKeepHalfAndOmitTrailingZero() {
        assertEquals("112/160", formatCredits(112.0) + "/" + formatCredits(160.0))
        assertEquals("112.5/160.5", formatCredits(112.5) + "/" + formatCredits(160.5))
        assertEquals("0.5", formatCredits(0.5))
        assertEquals("0", formatCredits(0.0))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LmsHomeCacheTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val account = "lms-home-test"
    private val route = AppRoute.Lms()
    private val cache = DataCache(app, account)
    private val dir = File(app.cacheDir, "data_cache" + AccountContext.suffixFor(account))

    @After fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test fun failureNoticeAloneDoesNotSuppressColdStartRetry() {
        HomeStats.markLmsUnavailable(app, account, online = true)
        assertEquals("下拉重试", HomeStats.pushed(app, route, account)?.detail)
        assertNull(HomeStats.readPushed(cache, route.id, includeFailureNotices = false))
        assertNull(HomeStats.pushed(app, route, "another-account"))
    }

    @Test fun offlineFailureKeepsSummaryButExpiresLastSuccess() {
        assertTrue(HomeStats.push(app, route, "上次作业", accountId = account))
        HomeStats.markFetched(app, route, account)
        fun stamp() = HomeStats.stamps(app, listOf(route), account).getValue(route.id)
        assertTrue(stamp() > 0)
        HomeStats.markLmsUnavailable(app, account, online = false)
        assertEquals(0L, stamp())
        assertEquals("上次作业", HomeStats.readPushed(cache, route.id, includeFailureNotices = false)?.value)
        assertTrue(HomeStats.pushed(app, route, account)?.detail.orEmpty().startsWith("同步失败"))
        assertTrue(HomeStats.push(app, route, null, accountId = account))
        assertNull(HomeStats.pushed(app, route, account))
    }

    @Test fun failedReplacementOrRemovalKeepsWarningUntilRecovery() {
        HomeStats.markLmsUnavailable(app, account, online = true)
        // 非空目录不能被文件替换，也不能直接删除。
        val target = File(dir, "home_stat_${route.id}.json").apply { mkdirs() }
        File(target, "sentinel").writeText("old")
        for (value in listOf("新作业", null)) {
            assertFalse(HomeStats.push(app, route, value, accountId = account))
            assertEquals("下拉重试", HomeStats.pushed(app, route, account)?.detail)
        }
        assertTrue(target.deleteRecursively())
        assertTrue(HomeStats.push(app, route, "新作业", "课程", accountId = account))
        assertEquals("课程", HomeStats.pushed(app, route, account)?.detail)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeRefreshThreadTest {
    @Test fun firstCacheAccessAfterReturningIsOffTheCallingThread() {
        val caller = Thread.currentThread()
        val access = mutableListOf<Thread>()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File {
                access.add(Thread.currentThread())
                // 在第一个缓存文件前取消，不发请求，也不会消费冷启动标记。
                throw CancellationException("cache probe")
            }
        }
        for (from in listOf(AppRoute.Attendance, AppRoute.Attendance, AppRoute.Library)) {
            try {
                runBlocking { HomeStatsRefresher.refreshDue(context, manager = null, focus = from) }
                throw AssertionError("Expected the refresh to reach the cache")
            } catch (e: CancellationException) {
                assertEquals("cache probe", e.message)
            }
        }
        // 每次都能重新进入说明取消后没有留住刷新锁。
        assertEquals(3, access.size)
        assertTrue(access.none { it === caller })
    }

    @Test fun focusedReturnWaitsForForegroundRefreshAndDropsStaleAccount() = runBlocking {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
            override fun getApplicationContext(): Context = this
            override fun getCacheDir(): File {
                if (reads.incrementAndGet() == 1) {
                    started.countDown()
                    check(release.await(15, TimeUnit.SECONDS))
                }
                throw CancellationException("cache probe")
            }
        }
        fun start(focus: AppRoute? = null) = async(start = CoroutineStart.UNDISPATCHED) {
            try {
                HomeStatsRefresher.refreshDue(context, manager = null, focus = focus)
                false
            } catch (e: CancellationException) {
                if (e.message != "cache probe") throw e
                true
            }
        }
        val foreground = start()
        try {
            assertTrue(started.await(10, TimeUnit.SECONDS))
            assertFalse(start().await()) // 另一轮定时刷新仍可跳过
            val old = start(AppRoute.Library)
            assertFalse(old.isCompleted)
            HomeSignals.clearAccountSignals()
            val current = start(AppRoute.Attendance)
            assertFalse(current.isCompleted)
            release.countDown()
            assertTrue(foreground.await())
            assertFalse(old.await())
            assertTrue(current.await())
            assertEquals(2, reads.get())
        } finally {
            release.countDown()
            HomeSignals.clearAccountSignals()
        }
    }

    @Test fun changingAccountsDetachesOldRefreshQueueAndSpinner() {
        HomeSignals.clearAccountSignals()
        try {
            val old = HomeSignals.refreshes
            HomeSignals.requestRefresh(force = true)
            assertTrue(HomeSignals.pullRefreshing)
            HomeSignals.clearAccountSignals()
            assertFalse(HomeSignals.pullRefreshing)
            assertFalse(HomeSignals.refreshes === old)
        } finally {
            HomeSignals.clearAccountSignals()
        }
    }
}
