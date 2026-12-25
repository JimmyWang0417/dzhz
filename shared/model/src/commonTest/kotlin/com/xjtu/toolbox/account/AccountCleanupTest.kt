package com.xjtu.toolbox.account

import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class AccountCleanupTest {
    @Test
    fun `一项失败，后面的照清，最后才报没清完`() {
        val done = mutableListOf<Int>()
        val cleanup = AccountCleanup()
        cleanup.step { done += 1 }
        cleanup.step { error("文件被占用") }
        cleanup.step { done += 3 }
        assertEquals(listOf(1, 3), done)
        assertEquals("文件被占用", assertFailsWith<AccountCleanupIncomplete> { cleanup.finish() }.cause?.message)
    }

    @Test
    fun `取消不当成没清完，立刻往外抛`() {
        assertFailsWith<CancellationException> { AccountCleanup().step { throw CancellationException("退出") } }
        AccountCleanup().finish()
    }
}
