package com.xjtu.toolbox.settings

import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.todayOnCampus
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.encodeURLParameter
import io.ktor.http.fromHttpToGmtDate
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock

internal sealed interface SponsorStock {
    data object Loading : SponsorStock

    /** 官网和爱发电都没读到，只能给两个链接。 */
    data object Unknown : SponsorStock
    data object Full : SponsorStock

    /**
     * 能投。[left] 是官网按北京时间汇总出的本月余量，官网没读到时为 `null`；[stock] 是爱发电库存，`null` = 不限。
     * [exact] 为 `false` 时余量没读到或太旧，不显示数字，也不拦着：宁可偶尔超收一点。
     */
    data class Available(val sku: String, val left: Int?, val stock: Int?, val exact: Boolean) : SponsorStock {
        val most: Int get() = minOf(left ?: Sponsor.MAX_YUAN, stock ?: Sponsor.MAX_YUAN, Sponsor.MAX_YUAN)
    }
}

/** 读一次的结果；[settled] 为 `false` 表示还不准，面板开着就接着重读。 */
internal data class SponsorReading(val stock: SponsorStock, val settled: Boolean)

/** 官网看板。[updatedAt] 是服务器上次从爱发电拉到订单的时间，拉取失败时停在旧的。 */
@Serializable
internal data class SponsorBoard(val capCents: Int, val monthCents: Int, val month: String = "", val updatedAt: Long? = null) {
    val left: Int get() = (capCents - monthCents) / 100
}

/** 1 元一份的那个型号。 */
internal data class SponsorItem(val sku: String, val stock: Int?)

internal object Sponsor {
    const val BOARD_URL = "https://dzhz.top/sponsors"
    private const val API = "https://dzhz.top/api/sponsors"
    private const val PLAN_ID = "cad018c801e811f2ac1652540083324c"

    /** 爱发电商品页，只在官网和爱发电接口都读不到时给：那边不知道每月目标，本月已满时不要给。 */
    const val ITEM_URL = "https://ifdian.net/item/$PLAN_ID"

    /** 爱发电的公开接口，不用密钥；官网读不到时靠它继续投喂。 */
    private const val AFDIAN_API = "https://ifdian.net/api/creator/get-plan-skus?plan_id=$PLAN_ID&is_ext="

    const val MAX_NAME = 20
    const val MAX_MESSAGE = 500
    const val MAX_YUAN = 10

    /** 服务器每小时拉一次订单，连着几次没拉到就不再显示具体余量。 */
    private const val STALE_MS = 3 * 3600_000L
    private val skuFormat = Regex("[a-f0-9]{32}")

    @Serializable
    private class Item(val planId: String, val sku: String, val stock: Int? = null)

    @Serializable
    private class AfdianReply(val ec: Int, val data: Data? = null) {
        @Serializable
        class Data(val list: List<Sku> = emptyList())

        @Serializable
        class Sku(@SerialName("sku_id") val id: String, val price: String = "", val stock: JsonPrimitive? = null)
    }

    fun parseBoard(body: String): SponsorBoard? = runCatching { AppJson.decodeFromString<SponsorBoard>(body) }.getOrNull()
        ?.takeIf { it.capCents > 0 && it.monthCents >= 0 }

    fun parseItem(body: String): SponsorItem? = runCatching { AppJson.decodeFromString<Item>(body) }.getOrNull()
        ?.takeIf { it.planId == PLAN_ID && it.sku.matches(skuFormat) && (it.stock ?: 0) >= 0 }
        ?.let { SponsorItem(it.sku, it.stock) }

    fun parseAfdian(body: String): SponsorItem? = runCatching { AppJson.decodeFromString<AfdianReply>(body) }.getOrNull()
        ?.takeIf { it.ec == 200 }?.data?.list
        ?.firstOrNull { it.price.toDoubleOrNull() == 1.0 && it.id.matches(skuFormat) }
        ?.let { sku -> SponsorItem(sku.id, sku.stock?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 }) }

    /** [now] 是读到看板时的时间；[knownFull] 表示本月早先读到过已满，官网读不到时仍算已满。 */
    fun judge(board: SponsorBoard?, now: Long, item: SponsorItem?, knownFull: Boolean): SponsorReading {
        if (board != null && board.left <= 0) return SponsorReading(SponsorStock.Full, settled = true)
        if (board == null && knownFull) return SponsorReading(SponsorStock.Full, settled = false)
        if (item == null) return SponsorReading(SponsorStock.Unknown, settled = false)
        val exact = board?.updatedAt?.let { now - it <= STALE_MS } == true
        return SponsorReading(SponsorStock.Available(item.sku, board?.left, item.stock, exact), settled = exact)
    }

    /** 重读没读到时，已经能投的不退回两个链接。 */
    fun merge(shown: SponsorStock, read: SponsorStock): SponsorStock =
        if (read == SponsorStock.Unknown && shown is SponsorStock.Available) shown else read

    /** 第 [failed] 次没读准之后等多久：3 秒起翻倍，最长一分钟。 */
    fun retryDelay(failed: Int): Long = minOf(3_000L shl minOf(failed, 5), 60_000L)

    /** 北京时间的 `YYYY-MM`。 */
    fun month(): String = todayOnCampus().toString().take(7)

    private class Page(val body: String, val date: Long?)

    /** 手机时间可能不准，优先用响应头里的。 */
    private suspend fun read(client: HttpClient, url: String, timeoutMs: Long = 5_000): Page? = try {
        withTimeoutOrNull(timeoutMs) {
            val response = client.get(url)
            if (!response.status.isSuccess()) return@withTimeoutOrNull null
            val date = runCatching { response.headers[HttpHeaders.Date]?.fromHttpToGmtDate()?.timestamp }.getOrNull()
            Page(response.bodyAsText(), date)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Throwable) { // 网页端连不上时抛的是 Error
        null
    }

    /** 三处同时读，官网慢或不通时不用再多等一轮；看板只等 3 秒，没赶上的先让人投，随后重读补上。 */
    suspend fun load(): SponsorReading = createToolboxClient().use { client ->
        coroutineScope {
            val item = async { read(client, "$API/item")?.let { parseItem(it.body) } }
            val direct = async { read(client, AFDIAN_API)?.let { parseAfdian(it.body) } }
            val page = read(client, API, timeoutMs = 3_000)
            val board = page?.let { parseBoard(it.body) }
            val full = board != null && board.left <= 0
            if (board != null) SponsorPrefs.fullMonth = if (full) board.month.ifEmpty { month() } else ""
            val sku = if (full) null else item.await() ?: direct.await()
            coroutineContext.cancelChildren()
            judge(board, page?.date ?: Clock.System.now().toEpochMilliseconds(), sku, SponsorPrefs.fullMonth == month())
        }
    }

    /** 后台按第一行的称呼和后续留言分别审核。 */
    fun remark(name: String, message: String): String {
        val display = name.trim().lineSequence().first().take(MAX_NAME)
        val note = message.trim().take(MAX_MESSAGE)
        if (display.isEmpty() && !note.startsWith("称呼：") && !note.startsWith("称呼:")) return note // l10n-ignore
        return "称呼：$display".let { if (note.isEmpty()) it else "$it\n$note" } // l10n-ignore
    }

    fun payUrl(sku: String, yuan: Int, name: String, source: String, message: String = ""): String = buildString {
        append("https://ifdian.net/order/create?product_type=1&plan_id=").append(PLAN_ID)
        append("&sku=").append("""[{"sku_id":"$sku","count":$yuan}]""".encodeURLParameter())
        append("&custom_order_id=").append("dzhz_$source".encodeURLParameter())
        val remark = remark(name, message)
        if (remark.isNotEmpty()) append("&remark=").append(remark.encodeURLParameter())
    }
}
