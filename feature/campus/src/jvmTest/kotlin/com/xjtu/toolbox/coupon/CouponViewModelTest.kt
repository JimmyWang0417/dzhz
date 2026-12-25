package com.xjtu.toolbox.coupon

import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** 加餐券编排（[CouponViewModel]）在 JVM 上的口径。 */
class CouponViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `打开即加载「可使用」，摘要只回写两档`() {
        val source = FakeCouponSource()
        val summary = mutableListOf<Pair<String, String?>>()
        val vm = CouponViewModel(source) { value, detail, _ -> summary += value to detail }

        assertEquals(CouponFilter.USABLE, vm.filter)
        assertEquals(2, vm.records.size)
        assertEquals(2, vm.total)
        assertTrue(!vm.isLoading)
        assertNull(vm.errorMessage)

        // 打开那次是 USABLE ⇒ 只回写「待使用」那一档；「待领取」还没查过不算数
        assertEquals(listOf("2 个待使用" to (null as String?)), summary)
        assertEquals(listOf("queryCoupons(USABLE, 1)"), source.calls)
    }

    @Test
    fun `换分类：清列表重拉，取消还没回来的上一条`() {
        val source = FakeCouponSource()
        val vm = CouponViewModel(source)
        vm.selectFilter(CouponFilter.AVAILABLE)

        assertEquals(CouponFilter.AVAILABLE, vm.filter)
        assertEquals(1, vm.records.size)
        assertEquals(1, vm.total)
        // 打开（USABLE,1）之后，换分类取消了它并发了（AVAILABLE,1）
        assertEquals(listOf("queryCoupons(USABLE, 1)", "queryCoupons(AVAILABLE, 1)"), source.calls)
        // 同一个分类再点一次是 no-op
        vm.selectFilter(CouponFilter.AVAILABLE)
        assertEquals(2, source.calls.size)
    }

    @Test
    fun `触底翻页：追加到列表尾部，翻页失败只提示、保住已有列表`() {
        val source = FakeCouponSource()
        val vm = CouponViewModel(source)

        vm.loadMore()
        assertEquals(4, vm.records.size, "第二页追加到已有两条后面")
        assertEquals(listOf("queryCoupons(USABLE, 1)", "queryCoupons(USABLE, 2)"), source.calls)

        // 翻页失败：loadMoreError 有值、列表还在
        source.failNext = IllegalStateException("boom")
        vm.loadMore()
        assertNotNull(vm.loadMoreError)
        assertEquals(4, vm.records.size, "翻页失败不丢列表")
        assertNull(vm.errorMessage, "翻页失败不占整页错误")
    }

    @Test
    fun `翻到空页就到底，不按偏大的总数接着翻`() {
        val source = FakeCouponSource().apply { totalOverride = 99; emptyFrom = 2 }
        val vm = CouponViewModel(source)
        assertEquals(99, vm.total)
        vm.loadMore()
        assertEquals(vm.records.size, vm.total, "条数和总数对上，界面就不再自动翻")
        assertEquals(2, vm.records.size)
    }

    @Test
    fun `初始加载失败：错误文案 + 可重试`() {
        val source = FakeCouponSource().apply { failNext = IllegalStateException("boom") }
        val vm = CouponViewModel(source)

        assertNotNull(vm.errorMessage)
        assertTrue(vm.records.isEmpty())

        source.failNext = null
        vm.load()
        assertNull(vm.errorMessage)
        assertEquals(2, vm.records.size)
    }

    @Test
    fun `领取：先查详情再激活，激活成功说详情标题，随后静默刷新`() {
        val source = FakeCouponSource()
        val vm = CouponViewModel(source)
        vm.receive(vm.records.first())
        assertEquals(listOf("queryCoupons(USABLE, 1)"), source.calls)
        vm.selectFilter(CouponFilter.AVAILABLE)
        val coupon = vm.records.single()

        vm.receive(coupon)

        assertEquals(
            listOf(
                "queryCoupons(USABLE, 1)", "queryCoupons(AVAILABLE, 1)",
                "getCouponDetail(CARD-假-0002)", "activate(CARD-假-0002)", "queryCoupons(AVAILABLE, 1)",
            ),
            source.calls,
        )
        assertEquals("劳动节放假加餐（假）", vm.statusMessage, "详情标题优先，兜底才是『已领取 X』")
        assertTrue(coupon.showCardId !in vm.receivingIds, "领完要退场")
    }

    @Test
    fun `同一张券在提交和刷新期间只领取一次`() {
        val activation = CompletableDeferred<Unit>()
        val refresh = CompletableDeferred<Unit>()
        val source = FakeCouponSource().apply { onActivate = { activation.await() } }
        val vm = CouponViewModel(source)
        vm.selectFilter(CouponFilter.AVAILABLE)
        val coupon = vm.records.single()
        source.beforeQuery = { refresh.await() }

        vm.receive(coupon)
        vm.receive(coupon)
        assertEquals(setOf(coupon.showCardId), vm.receivingIds)

        activation.complete(Unit)
        vm.receive(coupon)
        assertEquals(setOf(coupon.showCardId), vm.receivingIds)
        assertEquals(1, source.calls.count { it.startsWith("activate(") })

        refresh.complete(Unit)
        assertTrue(vm.receivingIds.isEmpty())
    }

    @Test
    fun `详情鉴权过期不会提交，提交鉴权过期不会重发或刷新`() {
        for (expireInDetail in listOf(true, false)) {
            val source = FakeCouponSource().apply {
                if (expireInDetail) onDetail = { throw FakeSessionExpired() }
                else onActivate = { throw FakeSessionExpired() }
            }
            val vm = CouponViewModel(source)
            vm.selectFilter(CouponFilter.AVAILABLE)
            vm.receive(vm.records.single())

            assertTrue(runBlocking { withTimeout0(vm) })
            assertEquals(if (expireInDetail) 0 else 1, source.calls.count { it.startsWith("activate(") })
            assertEquals(2, source.calls.count { it.startsWith("queryCoupons(") })
            assertNull(vm.statusMessage)
            assertTrue(vm.receivingIds.isEmpty())
        }
    }

    @Test
    fun `详情取消后不提交，已取消的提交响应不写提示或摘要`() {
        for (cancelInDetail in listOf(true, false)) {
            val source = FakeCouponSource().apply {
                if (cancelInDetail) onDetail = { throw CancellationException() }
                else onActivate = { currentCoroutineContext().cancel() }
            }
            var summaries = 0
            val vm = CouponViewModel(source) { _, _, _ -> summaries++ }
            vm.selectFilter(CouponFilter.AVAILABLE)
            vm.receive(vm.records.single())

            assertEquals(if (cancelInDetail) 0 else 1, source.calls.count { it.startsWith("activate(") })
            assertEquals(2, summaries)
            assertNull(vm.statusMessage)
            assertTrue(vm.receivingIds.isEmpty())
            vm.viewModelScope.cancel()
        }
    }

    @Test
    fun `只读来源仍可浏览和刷新，领取动作不会调用详情或激活`() {
        val source = FakeCouponSource(canActivate = false)
        var pushed = CouponSummary("旧摘要", null, 8)
        val pageSummary = CouponPageSummary(read = { pushed }, write = { pushed = it })
        val vm = CouponViewModel(source, onSummary = pageSummary::publish)
        assertEquals(8, pageSummary.entry()?.badge, "只查到一类，保留原角标")
        vm.selectFilter(CouponFilter.AVAILABLE)
        assertEquals(3, pageSummary.entry()?.badge, "两类都查到了，校园卡入口用最新角标")

        vm.receive(vm.records.single())
        assertEquals(listOf("queryCoupons(USABLE, 1)", "queryCoupons(AVAILABLE, 1)"), source.calls)
        assertTrue(vm.receivingIds.isEmpty())
        assertNull(vm.statusMessage)

        vm.refresh()
        assertEquals("queryCoupons(AVAILABLE, 1)", source.calls.last())
        assertEquals(3, source.calls.size)
        assertEquals(3, pageSummary.entry()?.badge)
    }

    @Test
    fun `领取后重拉第一页期间不翻页，拉完再翻不跳页`() {
        val source = FakeCouponSource()
        val vm = CouponViewModel(source)
        vm.selectFilter(CouponFilter.AVAILABLE)
        vm.loadMore()
        source.calls.clear()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        source.gate = gate

        vm.receive(vm.records.first())
        assertTrue(vm.isReloading && !vm.isLoading && !vm.isRefreshing, "静默重拉，不出加载态")
        vm.loadMore()
        gate.complete(Unit)
        assertEquals(listOf("queryCoupons(AVAILABLE, 1)"), source.calls.filter { it.startsWith("query") })

        vm.loadMore()
        assertEquals("queryCoupons(AVAILABLE, 2)", source.calls.last())
    }

    @Test
    fun `会话失效走 authExpired 那条流，不写成错误文案`() {
        val source = FakeCouponSource().apply { failNext = FakeSessionExpired() }
        val vm = CouponViewModel(source)

        assertNull(vm.errorMessage, "会话失效不是「加载失败」，交给导航层去重登")
        assertTrue(runBlocking { withTimeout0(vm) }, "authExpired 应当发出一枪")
    }

    /** 收一枪 `authExpired`（CONFLATED 通道；用单测调度器时它已经发出来了）。 */
    private suspend fun withTimeout0(vm: CouponViewModel): Boolean =
        kotlinx.coroutines.withTimeoutOrNull(1_000L) { vm.authExpired.first() } != null
}

/** 「站点登录态已失效」的假异常。 */
private class FakeSessionExpired : RuntimeException("登录态已失效"), SessionExpiredFailure

/** 记账用的假取数实现：把调用顺序记下来，并允许在某一步注入失败。 */
private class FakeCouponSource(override val canActivate: Boolean = true) : CouponSource {

    val calls: MutableList<String> = mutableListOf()
    var failNext: Throwable? = null
    var beforeQuery: suspend () -> Unit = {}
    var onDetail: suspend () -> Unit = {}
    var onActivate: suspend () -> Unit = {}
    /** 服务端报的总数；null = 和这一页的条数一样。 */
    var totalOverride: Int? = null
    var emptyFrom = Int.MAX_VALUE
    /** 给了就等它放行再回结果。 */
    var gate: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    override suspend fun queryCoupons(
        filter: CouponFilter,
        page: Int,
        pageSize: Int,
    ): CouponPage {
        calls += "queryCoupons(${filter.name}, $page)"
        gate?.await()
        failNext?.let { throw it }
        beforeQuery()
        if (page >= emptyFrom) return CouponPage(emptyList(), totalOverride ?: 0)
        val records = when (filter) {
            CouponFilter.USABLE ->
                listOf(record("CARD-假-0001", "劳动节加餐券（假）"), record("CARD-假-0003", "毕业季加餐券（假）"))
            CouponFilter.AVAILABLE ->
                listOf(record("CARD-假-0002", "校庆加餐券（假）"))
            else -> emptyList()
        }
        return CouponPage(records, totalOverride ?: records.size)
    }

    override suspend fun getCouponDetail(showCardId: String): CouponDetail {
        calls += "getCouponDetail($showCardId)"
        onDetail()
        return CouponDetail(
            showCardId = showCardId,
            voucherName = "劳动节加餐券（假）",
            title = "劳动节放假加餐（假）",
            description = "凭券在指定食堂兑换（假）",
            amountFen = 500L,
            leftAmountFen = 500L,
            startDate = "2026-05-01",
            endDate = "2026-05-31 23:59",
            batchId = "BATCH-1",
            imageUrl = "",
            closedPacketImageUrl = "",
            openPacketImageUrl = "",
        )
    }

    override suspend fun activateCoupon(showCardId: String) {
        calls += "activate($showCardId)"
        onActivate()
    }

    override suspend fun loadImage(url: String): ByteArray? = null

    private fun record(cardId: String, name: String) = CouponRecord(
        sendId = "S-$cardId",
        showCardId = cardId,
        voucherName = name,
        typeName = "加餐券",
        amountFen = 500L,
        leftAmountFen = 500L,
        leftCount = 1,
        startDate = "2026-05-01",
        endDate = "2026-05-31 23:59",
        imageUrl = "",
    )
}