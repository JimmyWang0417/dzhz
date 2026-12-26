package com.xjtu.toolbox.web

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** 页面根部的短信验证：有请求等着才问，问到了就弹，取消了不再弹。 */
@OptIn(ExperimentalCoroutinesApi::class)
class WebMfaTest {
    private var state = MfaState(pending = false)
    private var polls = 0
    private var submitFails = false
    private val activity = ServeActivity()

    private fun TestScope.source() = WebMfaSource(
        backgroundScope,
        poll = { polls++; Result.success(state) },
        submit = { _, _ -> if (submitFails) Result.failure(IllegalStateException("断网")) else Result.success(state) },
        cancel = { Result.success(state) },
    ).also { source -> backgroundScope.launch { source.watch(activity.waiting) } }

    private fun TestScope.tick() {
        advanceTimeBy(MFA_POLL_INTERVAL_MS)
        runCurrent()
    }

    @Test
    fun quickRequestsAreNeverPolled() = runTest {
        source()
        repeat(5) {
            activity.begin()
            advanceTimeBy(500)
            activity.end()
            advanceTimeBy(500)
        }
        tick()
        assertEquals(0, polls)
    }

    @Test
    fun anyWaitingRequestBringsTheDialogUpAndClosesWithIt() = runTest {
        val source = source()
        activity.begin()
        state = MfaState(pending = true, id = "1", siteName = "教务系统", rejections = 0)
        tick()
        val request = assertNotNull(source.activeMfaRequest.value)
        assertEquals("教务系统", request.siteName)

        state = state.copy(rejections = 1)
        tick()
        assertEquals(request, source.activeMfaRequest.value, "输错一次还是同一个弹窗")
        assertEquals(1, request.rejections.value)

        activity.end()
        runCurrent()
        assertNull(source.activeMfaRequest.value)
    }

    @Test
    fun cancelledPromptStaysAwayButTheNextOneShows() = runTest {
        val source = source()
        activity.begin()
        state = MfaState(pending = true, id = "1", siteName = "教务系统")
        tick()
        source.activeMfaRequest.value!!.cancel()
        tick()
        assertNull(source.activeMfaRequest.value)

        // 登录随即结束，没机会问到「已经收掉」；接着同一个站点又要验证码
        activity.end()
        runCurrent()
        activity.begin()
        state = MfaState(pending = true, id = "2", siteName = "教务系统")
        tick()
        assertNotNull(source.activeMfaRequest.value, "下一次登录再要验证码，照样弹")
    }

    @Test
    fun failedSubmitGivesAFreshPrompt() = runTest {
        val source = source()
        activity.begin()
        state = MfaState(pending = true, id = "1", siteName = "教务系统")
        tick()
        val first = source.activeMfaRequest.value!!
        submitFails = true
        first.submit("123456")
        runCurrent()
        assertNotSame(first, assertNotNull(source.activeMfaRequest.value))
    }
}
