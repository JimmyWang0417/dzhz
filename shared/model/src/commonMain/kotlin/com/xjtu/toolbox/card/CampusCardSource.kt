package com.xjtu.toolbox.card

import com.xjtu.toolbox.account.AccountContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.LocalDate

/** 校园卡的取数端口：屏与 ViewModel 都在 `:core`，两端各自填同一批字段。 */
interface CampusCardSource {

    /** 将一次详情刷新中的并发读取和写回绑定到同一代次。无并发缓存的实现可以复用自身。 */
    fun forRefresh(): CampusCardSource = this

    /** 卡面信息（余额、待入账、挂失/冻结、卡类型）。 */
    suspend fun card(): CardInfo

    /** [from]..[to] 的流水按页取：[page] 从 1 开始，返回 (服务端总数, 当页流水)。 */
    suspend fun transactions(
        from: LocalDate,
        to: LocalDate,
        page: Int = 1,
        pageSize: Int = 50,
    ): Pair<Int, List<Transaction>>

    /** 上次落盘的那份快照（余额 + 今日消费 + 落盘时间），已裁到 [from]..[to]；没有缓存返回 null。 */
    suspend fun snapshot(
        from: LocalDate,
        to: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    ): CampusCardSnapshot?

    /** 只把卡面写回首页卡片与桌面小组件读的那组 key（余额 / 卡名 / 落盘时刻）。 */
    suspend fun persistCard(
        card: CardInfo,
        accountId: String? = AccountContext.activeAccountId,
    )

    /** 把这次取到的数据写回：[card] + [transactions] 覆盖 [from]..[to]。 */
    suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    )

    /** 余额请求失败时只更新流水及其统计。没有本地存储的端无需处理。 */
    suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    ) = Unit
}

/** 按服务端总数拉全部分页。 */
suspend fun CampusCardSource.allTransactions(
    startDate: LocalDate,
    endDate: LocalDate,
    maxPages: Int = 80,
    pageSize: Int = 50,
    allowIncomplete: Boolean = false,
): List<Transaction> {
    if (maxPages <= 0 || pageSize <= 0) {
        throw RuntimeException("查询校园卡流水的分页参数必须为正数")
    }
    val (total, firstPage) = transactions(startDate, endDate, 1, pageSize)
    if (total == 0) return emptyList()
    if (firstPage.isEmpty()) {
        if (allowIncomplete) return emptyList()
        throw RuntimeException("查询校园卡流水返回了残缺流水数据")
    }

    val records = firstPage.toMutableList()
    val seenPages = mutableSetOf(pageSignature(firstPage))
    val computedPages = maxOf(1, (total + pageSize - 1) / pageSize)
    val totalPages = minOf(computedPages, maxPages)
    if (records.size > total) {
        throw RuntimeException("查询校园卡流水返回的流水记录超过总数")
    }
    if (records.size == total) return records
    if (totalPages <= 1) {
        if (allowIncomplete) return records
        throw RuntimeException("查询校园卡流水返回了残缺流水数据")
    }

    // 其余分页最多 3 路并发，每页 45 秒超时
    val pageDispatcher = Dispatchers.Default.limitedParallelism(3)
    val gate = Semaphore(3)
    coroutineScope {
        val pages = (2..totalPages).map { page ->
            page to async(pageDispatcher) { gate.withPermit { withTimeout(45_000) { transactions(startDate, endDate, page, pageSize) } } }
        }
        for ((page, deferred) in pages) {
            val (pageTotal, batch) = try {
                deferred.await()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw RuntimeException("查询校园卡流水第${page}页失败，请检查网络后重试", e)
            }
            if (pageTotal != total) {
                throw RuntimeException("查询校园卡流水返回的总数在分页过程中发生变化")
            }
            if (batch.isNotEmpty()) {
                val signature = pageSignature(batch)
                if (!seenPages.add(signature)) {
                    throw RuntimeException("查询校园卡流水返回了重复分页数据")
                }
                records += batch
            }
            if (records.size > total) {
                throw RuntimeException("查询校园卡流水返回的流水记录超过总数")
            }
        }
    }
    if (records.size == total) return records
    if (allowIncomplete) return records
    throw RuntimeException("查询校园卡流水返回了残缺流水数据")
}

/** 从第 1 页往后拉，拉到某页里出现 [isKnown] 的流水为止。 */
suspend fun CampusCardSource.transactionsUntilKnown(
    startDate: LocalDate,
    endDate: LocalDate,
    maxPages: Int,
    pageSize: Int = 50,
    isKnown: (Transaction) -> Boolean,
): List<Transaction> {
    val records = mutableListOf<Transaction>()
    val seenPages = mutableSetOf<String>()
    // 碰到已知记录后再多拉一页：离线终端晚上传的流水按交易时间排在已知记录之后，只拉到第一条已知就停会永远漏掉
    var extra = -1
    for (page in 1..maxPages) {
        val (total, batch) = transactions(startDate, endDate, page, pageSize)
        if (batch.isEmpty() && records.size < total) throw RuntimeException("查询校园卡流水返回了残缺流水数据")
        if (batch.isNotEmpty() && !seenPages.add(pageSignature(batch))) throw RuntimeException("查询校园卡流水返回了重复分页数据")
        records += batch
        if (records.size >= total) return records
        if (extra < 0 && batch.any(isKnown)) extra = EXTRA_PAGES_AFTER_KNOWN
        else if (extra > 0) extra--
        if (extra == 0) return records
    }
    throw RuntimeException("校园卡流水较多，尚未拉取完整，请缩小日期范围后重试")
}

/** 碰到已知记录后多拉几页（见 [transactionsUntilKnown]）。 */
private const val EXTRA_PAGES_AFTER_KNOWN = 1

private fun pageSignature(batch: List<Transaction>): String = batch.joinToString("\n") { it.uniqueKey() }
