package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SiteSession
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class)
class SsActivityViewModelJvmTest {

    /** 没接会话的站点：一取数就失败，不碰网络。 */
    private class DetachedSite : SiteSession("ss-test", "智慧社区") {
        override suspend fun runLogin(username: String, password: String, backendHint: SessionBackend?) = error("不该登录")
    }

    // 和真机一样：主线程上 launch 当场执行到第一个挂起点
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `构造时就开始加载，不会读到还没初始化的属性`() = runBlocking {
        val vm = SsActivityViewModel(DetachedSite())
        // 读到未初始化的属性时协程直接崩，加载状态永远收不了尾
        withTimeoutOrNull(5_000) { while (vm.loading) delay(20) }
        assertFalse(vm.loading)
    }
}
