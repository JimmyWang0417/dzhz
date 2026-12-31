package com.xjtu.toolbox.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.main.PageRelogin.Phase
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.isActive
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class PageReloginTest {
    private var now = 100_000L
    private val times = ReloginTimes { now }
    private val page = PageRelogin("me|coupon", times)

    /** 每次登录一份，由用例给出结果。 */
    private val logins = mutableListOf<CompletableDeferred<Boolean>>()

    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    private fun PageRelogin.report(hasContent: () -> Boolean = { false }) =
        expired(hasContent) { CompletableDeferred<Boolean>().also { logins += it }.await() }

    private fun signedIn(ok: Boolean) { logins.last().complete(ok) }

    @Test
    fun firstExpirySignsInAgainAndReplacesThePage() {
        page.report()
        assertEquals(Phase.Relogin, page.phase)
        val before = page.models
        val oldRequests = OldPage().also { before.put("page", it) }.viewModelScope

        signedIn(true)
        assertEquals(Phase.Content, page.phase)
        assertEquals(1, page.round)
        assertNotSame(before, page.models)
        assertFalse(oldRequests.isActive)
    }

    @Test
    fun expiringRightAfterSigningInStopsUntilTheUserRetries() {
        page.report()
        signedIn(true)
        val first = page.models
        now += ReloginTimes.WINDOW_MS - 1

        page.report()
        assertEquals(Phase.Failed, page.phase)
        assertEquals(1, logins.size)
        assertEquals(1, page.round)

        page.retry()
        assertEquals(Phase.Relogin, page.phase)
        signedIn(true)
        assertEquals(2, page.round)
        assertNotSame(first, page.models)
    }

    @Test
    fun aLaterExpirySignsInAgain() {
        page.report()
        signedIn(true)
        now += ReloginTimes.WINDOW_MS

        page.report()
        assertEquals(Phase.Relogin, page.phase)
    }

    @Test
    fun failedSignInKeepsThePageAndIgnoresRepeatedReports() {
        page.report()
        page.report()
        assertEquals(1, logins.size)
        signedIn(false)
        assertEquals(Phase.Failed, page.phase)
        assertEquals(0, page.round)

        page.report()
        assertEquals(Phase.Failed, page.phase)
        assertTrue(page.dismiss())
        assertEquals(Phase.Content, page.phase)
    }

    /** 登不上之后页面留着，别的请求隔多久再报都不能又去登录学校；用户点重试才登。 */
    @Test
    fun reportsAfterAFailedSignInNeverSignInAgainOnTheirOwn() {
        page.report { true }
        signedIn(false)
        page.dismiss()
        now += ReloginTimes.WINDOW_MS

        page.report { true }
        assertEquals(Phase.Failed, page.phase)
        assertEquals(1, logins.size)

        page.retry()
        signedIn(true)
        now += ReloginTimes.WINDOW_MS
        page.report()
        assertEquals(Phase.Relogin, page.phase)
    }

    /** 退出去马上再打开是一份新的页面：仍在时间窗里，不能又自动登一次。换了账号会话的重新算。 */
    @Test
    fun aFreshlyOpenedPageStaysInTheSameWindow() {
        page.report()
        signedIn(true)

        val again = PageRelogin("me|coupon", times)
        again.report()
        assertEquals(Phase.Failed, again.phase)

        val otherAccount = PageRelogin("other|coupon", times)
        otherAccount.report()
        assertEquals(Phase.Relogin, otherAccount.phase)
    }

    @Test
    fun reopeningAFailedPageLaterTriesAgain() {
        page.report()
        signedIn(false)
        page.reopened()
        assertEquals(Phase.Failed, page.phase)

        now += ReloginTimes.WINDOW_MS
        page.reopened()
        assertEquals(Phase.Relogin, page.phase)
    }

    /** 切账号会取消登录任务：页面还在的话按没登上算，不能停在等待画面。 */
    @Test
    fun aCancelledSignInCountsAsFailed() {
        page.report()
        logins.last().cancel(CancellationException("切换账号"))
        assertEquals(Phase.Failed, page.phase)
    }

    /** 页面离开后登录才有结果的，不再动它。 */
    @Test
    fun leavingThePageDropsTheResult() {
        val store = ViewModelStore().apply { put("relogin", page) }
        page.report()
        store.clear()
        signedIn(true)
        assertEquals(0, page.round)
    }

    /** 页面手上有内容时，重登期间和登不上之后都留着；下一次失效按那时有没有内容重新算。 */
    @Test
    fun contentStaysWhileSigningInAndAfterFailing() {
        page.report { true }
        assertTrue(page.keepContent)
        signedIn(false)
        assertTrue(page.keepContent)
        page.dismiss()

        page.report { false }
        assertFalse(page.keepContent)
    }

    /** 重登期间用户换了筛选、内容清空了：登不上时要停在报错画面，不能当成有内容收起来。 */
    @Test
    fun contentClearedWhileSigningInIsNoLongerKept() {
        var records = listOf("券")
        page.report { records.isNotEmpty() }
        assertTrue(page.keepContent)

        records = emptyList()
        signedIn(false)
        assertFalse(page.keepContent)
        assertEquals(Phase.Failed, page.phase)
    }

    private class OldPage : ViewModel()
}
