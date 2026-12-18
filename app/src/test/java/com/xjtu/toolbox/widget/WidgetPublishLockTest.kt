package com.xjtu.toolbox.widget

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.dev.DemoOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * #1033：小组件发布不持 DemoOptions / AccountContext 的锁。Android 16 的 updateAppWidget 会同步等本进程
 * RemoteViewsService 的 onDataSetChanged() 返回，持锁发布时回调线程再来拿锁就互等，主线程随后 ANR。
 */
class WidgetPublishLockTest {
    @Test fun `发布期间不持锁，回调线程能拿到同一把锁`() {
        var published = false
        DemoOptions.publishWidgetIfCurrent(DemoOptions.generation, onStale = {}) {
            assertFalse(Thread.holdsLock(DemoOptions))
            assertFalse(Thread.holdsLock(AccountContext))
            // 模拟桌面同步回调 onDataSetChanged：另一线程拿 DemoOptions 的锁，发布方在这里等它做完
            val done = CountDownLatch(1)
            thread { DemoOptions.publishIfCurrent(DemoOptions.generation) { done.countDown() } }
            assertTrue("回调线程拿不到锁，死锁", done.await(2, TimeUnit.SECONDS))
            published = true
        }
        assertTrue(published)
    }

    @Test fun `发布途中切号要补一次刷新，没切就不补`() {
        var stale = 0
        DemoOptions.publishWidgetIfCurrent(DemoOptions.generation, onStale = { stale++ }) {}
        assertEquals(0, stale)
        DemoOptions.publishWidgetIfCurrent(DemoOptions.generation, onStale = { stale++ }) {
            SessionManager.advanceSwitchEpoch()
        }
        assertEquals(1, stale)
    }

    @Test fun `发布前就过期的什么都不发`() {
        var published = false
        DemoOptions.publishWidgetIfCurrent(DemoOptions.generation - 1, onStale = {}) { published = true }
        assertFalse(published)
    }
}
