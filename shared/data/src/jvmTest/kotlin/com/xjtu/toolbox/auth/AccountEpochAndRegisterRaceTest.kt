package com.xjtu.toolbox.auth

import com.xjtu.toolbox.account.AccountContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * CodeRabbit 八轮的两个可控并发覆盖：
 * 1. [AccountContext.advanceSwitchEpoch] 跨实例原子——前台与 headless 两个 SessionManager
 *    实例都会经 reconfigureForAccount 推进全局代数，丢一次递增等于代数回退，
 *    旧账号快照会重新通过等值校验。这里用多线程并发递增验证不丢增量（不回退）。
 * 2. [SessionManager.register] 的「bind + 入表」与 [SessionManager.reconfigureForAccount]
 *    的重绑遍历共锁（sitesLock）——并发交错后每个站点必须绑在当前账号的 backend 上，
 *    不允许出现「绑着旧账号 backend 又漏掉重绑」的站点。
 */
class AccountEpochAndRegisterRaceTest {

    private class EmptySite(key: String) : SiteSession(key, "并发测试站") {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = Unit
    }

    @Test
    fun `并发推进代数不丢增量`() {
        val threads = 8
        val perThread = 5_000
        val start = AccountContext.switchEpoch
        val pool = Executors.newFixedThreadPool(threads)
        val ready = CountDownLatch(threads)
        val go = CountDownLatch(1)
        val futures = (1..threads).map {
            pool.submit<Long> {
                ready.countDown()
                go.await()
                var last = 0L
                repeat(perThread) { last = AccountContext.advanceSwitchEpoch() }
                last
            }
        }
        assertTrue(ready.await(5, TimeUnit.SECONDS))
        go.countDown()
        val lasts = futures.map { it.get(30, TimeUnit.SECONDS) }
        pool.shutdown()
        // 每个线程看到的末值单调；总增量一个不少（丢了任何一次，末值就到不了 start + N*M）
        assertEquals(start + threads.toLong() * perThread, AccountContext.switchEpoch)
        assertEquals(threads.toLong() * perThread, lasts.maxOrNull()!! - start)
    }

    @Test
    fun `代数推进后旧快照的等值校验必须拒绝`() {
        val epoch = AccountContext.advanceSwitchEpoch()
        AccountContext.advanceSwitchEpoch()
        assertNotEquals(epoch, AccountContext.switchEpoch)
    }

    @Test
    fun `register 与切号重绑并发交错后站点仍绑在当前账号的 backend 上`() {
        val mgr = SessionManager()
        val pool = Executors.newFixedThreadPool(4)
        try {
            repeat(60) { round ->
                val suffixA = "_race${round * 2}"
                val suffixB = "_race${round * 2 + 1}"
                val errors = mutableListOf<Throwable>()
                val t1 = pool.submit {
                    try { mgr.reconfigureForAccount(suffixA) } catch (e: Throwable) { synchronized(errors) { errors += e } }
                }
                val t2 = pool.submit {
                    try { mgr.register(EmptySite("s$round")) } catch (e: Throwable) { synchronized(errors) { errors += e } }
                }
                val t3 = pool.submit {
                    try { mgr.reconfigureForAccount(suffixB) } catch (e: Throwable) { synchronized(errors) { errors += e } }
                }
                t1.get(10, TimeUnit.SECONDS); t2.get(10, TimeUnit.SECONDS); t3.get(10, TimeUnit.SECONDS)
                assertTrue("交错中出现异常：$errors", errors.isEmpty())
                // 不论交错顺序如何，最终每个已注册站点都必须绑在「当前账号命名空间」的 backend 上；
                // register 若晚于最后一次切号，bind 拿到的也是新 backend——两种顺序都满足同一断言
                val expected = mgr.backend(AccessMode.NORMAL)
                for (key in mgr.registeredSiteKeys()) {
                    val site = mgr.getSiteOrNull(key) ?: continue
                    assertSame("round=$round site=$key 绑着旧账号 backend", expected, site.backend)
                }
            }
        } finally {
            pool.shutdown()
        }
    }
}
