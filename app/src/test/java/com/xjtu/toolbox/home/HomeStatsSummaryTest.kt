package com.xjtu.toolbox.home

import android.app.Application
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
