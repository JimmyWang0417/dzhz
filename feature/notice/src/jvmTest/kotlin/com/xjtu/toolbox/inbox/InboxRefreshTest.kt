package com.xjtu.toolbox.inbox

import com.xjtu.toolbox.error.AuthenticationCancelled
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class InboxRefreshTest {
    private class Cancelled : RuntimeException("已取消验证"), AuthenticationCancelled

    private class Source(private val failure: Exception?) : InboxSource {
        var localRequeries = 0
        override suspend fun refresh(account: String?) { failure?.let { throw it } }
        override fun isDue(account: String?, now: Long) = true
        override suspend fun afterRefresh(data: InboxData) { localRequeries++ }
    }

    @Test
    fun `学校那几路失败照样补拉，用户取消了登录验证就不补拉`() = runTest {
        val broken = Source(IllegalStateException("HTTP 502"))
        assertFailsWith<IllegalStateException> { broken.refreshWithLocal("a", InboxData()) }
        assertEquals(1, broken.localRequeries)

        val cancelled = Source(Cancelled())
        assertFailsWith<Cancelled> { cancelled.refreshWithLocal("a", InboxData()) }
        assertEquals(0, cancelled.localRequeries)
    }
}
