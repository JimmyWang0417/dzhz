package com.xjtu.toolbox.ss

import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeout

@OptIn(ExperimentalCoroutinesApi::class)
class SsActivityViewModelJvmTest {

    /** 默认一取数就失败，不碰网络。 */
    private open class DetachedSource(private val failure: Throwable = IllegalStateException("没接会话")) : SsActivitySource {
        override suspend fun list(keyword: String, order: SsActivityOrder, page: Int, pageSize: Int): List<SsActivity> = throw failure
        override suspend fun groupProofCandidates(perWord: Int): List<SsActivity> = throw failure
        override suspend fun detail(id: String): SsActivityDetail = throw failure
        override suspend fun apply(id: String) = throw failure
        override suspend fun cancel(id: String) = throw failure
        override suspend fun signIn(id: String, code: String) = throw failure
        override suspend fun myApplies(page: Int, pageSize: Int): List<SsMyApply> = throw failure
        override suspend fun image(url: String): ByteArray? = null
        override fun webUrl(id: String) = "https://fixture.test/$id"
    }

    private class Expired : RuntimeException("登录态已失效"), SessionExpiredFailure

    private fun activity(id: String) =
        SsActivity(id, "活动$id", "", "", "", "", SsActivityStatus.UPCOMING, 0, "", null)

    private suspend fun SsActivityViewModel.settle() = withTimeout(5_000) { while (loading) delay(20) }

    // 和真机一样：主线程上 launch 当场执行到第一个挂起点
    @BeforeTest fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @AfterTest fun tearDown() {
        AppLocale.overrideForTest(null)
        Dispatchers.resetMain()
    }

    @Test
    fun `构造时就开始加载，不会读到还没初始化的属性`() = runBlocking {
        val vm = SsActivityViewModel(DetachedSource())
        // 读到未初始化的属性时协程直接崩，加载状态永远收不了尾
        vm.settle()
        assertFalse(vm.loading)
    }

    @Test
    fun `「集体活动」选中后可以取消，回到原来的列表`() = runBlocking {
        val vm = SsActivityViewModel(object : DetachedSource() {
            override suspend fun list(keyword: String, order: SsActivityOrder, page: Int, pageSize: Int) = listOf(activity("全部"))
            override suspend fun groupProofCandidates(perWord: Int) = listOf(activity("讲座"))
        })
        vm.settle()
        vm.showGroupProof()
        vm.settle()
        assertEquals(listOf("讲座"), vm.activities.map { it.id })

        vm.sortBy(vm.order)
        vm.settle()
        assertFalse(vm.groupProof)
        assertEquals(listOf("全部"), vm.activities.map { it.id })
    }

    @Test
    fun `连着换排法时，被取消的那轮不报错、也不提前结束加载`() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val vm = SsActivityViewModel(object : DetachedSource() {
            override suspend fun list(keyword: String, order: SsActivityOrder, page: Int, pageSize: Int): List<SsActivity> {
                if (order == SsActivityOrder.POINTS) gate.await() else if (order == SsActivityOrder.HOT) awaitCancellation()
                return listOf(activity(order.name))
            }
        })
        vm.settle()
        vm.sortBy(SsActivityOrder.HOT)
        vm.sortBy(SsActivityOrder.POINTS)
        delay(100)
        assertTrue(vm.loading)
        assertNull(vm.error)
        gate.complete(Unit)
        vm.settle()
        assertEquals(listOf("POINTS"), vm.activities.map { it.id })
        assertNull(vm.error)
    }

    @Test
    fun `没有原因的失败，提示跟着界面语言变`() = runBlocking {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val vm = SsActivityViewModel(DetachedSource(RuntimeException()))
        vm.settle()
        val zh = vm.error
        assertTrue(!zh.isNullOrBlank())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertNotEquals(zh, vm.error)
    }

    @Test
    fun `刷新失败留着原来的列表；换了条件才失败的，不拿上一次的结果顶着`() = runBlocking {
        var failing = false
        val vm = SsActivityViewModel(object : DetachedSource() {
            override suspend fun list(keyword: String, order: SsActivityOrder, page: Int, pageSize: Int): List<SsActivity> =
                if (failing) throw Expired() else listOf(activity("全部"))
        })
        vm.settle()
        failing = true
        vm.reload()
        vm.settle()
        assertEquals(listOf("全部"), vm.activities.map { it.id })
        assertNull(vm.error)
        assertEquals("登录态已失效", vm.toast)

        vm.sortBy(SsActivityOrder.HOT)
        vm.settle()
        assertTrue(vm.activities.isEmpty())
        assertEquals("登录态已失效", vm.error)
    }

    @Test
    fun `登录失效时通知宿主`() = runBlocking {
        val vm = SsActivityViewModel(DetachedSource(Expired()))
        withTimeout(5_000) { vm.authExpired.first() }
        vm.settle()
        assertEquals("登录态已失效", vm.error)
    }
}
