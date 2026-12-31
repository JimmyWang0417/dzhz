package com.xjtu.toolbox.settings

import com.xjtu.toolbox.core.net.createToolboxClient
import com.xjtu.toolbox.util.AppJson
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** 本月还能不能投喂，以爱发电上 1 元一份的那个型号的库存为准。 */
internal sealed interface SponsorStock {
    data object Loading : SponsorStock

    /** 没读到，界面改为打开商品页。 */
    data object Unknown : SponsorStock

    data object SoldOut : SponsorStock

    /** [left] 是本月还剩几份，`null` = 不限。 */
    data class Available(val sku: String, val left: Int?) : SponsorStock {
        /** 这一次最多几元。 */
        val most: Int get() = minOf(left ?: Sponsor.MAX_YUAN, Sponsor.MAX_YUAN)
    }
}

/**
 * 爱发电的投喂入口。用「商品」而不是订阅方案：付一次算一次，没有月份可选。
 * 商品 1 元一份，给几元就是买几份；每月上限就是库存，卖完即停，补货和停用都不用发版。
 */
internal object Sponsor {
    /** 商品编号。 */
    const val PLAN_ID = "cad018c801e811f2ac1652540083324c"

    const val MAX_NAME = 20

    /** 一次最多几元。 */
    const val MAX_YUAN = 10

    @Serializable
    private class Reply(val ec: Int, val data: Data? = null) {
        @Serializable
        class Data(val list: List<Sku> = emptyList())

        @Serializable
        class Sku(@SerialName("sku_id") val id: String, val price: String = "", val stock: JsonPrimitive? = null)
    }

    fun parse(body: String): SponsorStock {
        val sku = runCatching { AppJson.decodeFromString<Reply>(body) }.getOrNull()
            ?.takeIf { it.ec == 200 }?.data?.list
            ?.firstOrNull { it.price.toDoubleOrNull() == 1.0 }
            ?: return SponsorStock.Unknown
        val left = sku.stock?.contentOrNull?.toIntOrNull()
        return if (left != null && left <= 0) SponsorStock.SoldOut else SponsorStock.Available(sku.id, left)
    }

    suspend fun load(): SponsorStock = try {
        withTimeoutOrNull(6_000) {
            createToolboxClient().use { client ->
                val reply = client.get("https://ifdian.net/api/creator/get-plan-skus?plan_id=$PLAN_ID&is_ext=")
                if (reply.status.isSuccess()) parse(reply.bodyAsText()) else SponsorStock.Unknown
            }
        } ?: SponsorStock.Unknown
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SponsorStock.Unknown
    }

    val itemUrl get() = "https://ifdian.net/item/$PLAN_ID"

    /** [name] 进留言框，付款前看得到也能改；[source] 是版本号和系统，随订单返回，不含账号信息。 */
    fun payUrl(sku: String, yuan: Int, name: String, source: String, plan: String = PLAN_ID): String = buildString {
        append("https://ifdian.net/order/create?product_type=1&plan_id=").append(plan)
        append("&sku=").append("""[{"sku_id":"$sku","count":$yuan}]""".encodeURLParameter())
        append("&custom_order_id=").append("dzhz_$source".encodeURLParameter())
        name.trim().take(MAX_NAME).takeIf { it.isNotEmpty() }?.let { append("&remark=").append("称呼：$it".encodeURLParameter()) } // l10n-ignore
    }
}
