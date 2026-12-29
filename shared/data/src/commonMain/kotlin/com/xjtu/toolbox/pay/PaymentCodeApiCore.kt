// l10n-ignore-file
package com.xjtu.toolbox.pay

import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import com.xjtu.toolbox.util.safeLong
import kotlinx.serialization.json.JsonPrimitive
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.arr
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.safeString

private const val BASE_URL = "https://ncard.xjtu.edu.cn"

internal enum class PaymentEndpoint(val url: String) {
    CODE("$BASE_URL/berserker-app/authCode/batchGetBarCodeGet?payacc=000&voucherType=1&synAccessSource=h5"),
    VOUCHERS("$BASE_URL/berserker-app/vouchers/list?synAccessSource=h5"),
    SELECTION("$BASE_URL/berserker-app/vouchers/updateVoucherStatus");

    val headers get() = mapOf(
        "synAccessSource" to "h5",
        "Accept" to "application/json, text/plain, */*",
        "Referer" to "$BASE_URL/plat/pay?lite=1&payacc=000&payid=0",
    )
}

/** 校园卡鉴权保留在账号会话内；绝不记录响应内容或付款码。 */
internal class PaymentCodeApiCore(
    private val authenticated: () -> Boolean,
    private val send: suspend (PaymentEndpoint, String?) -> String,
) : PaymentCodeSource {
    override fun authenticate() {
        if (!authenticated()) throw RuntimeException("校园卡未登录，无法获取付款码")
    }

    private suspend fun read(endpoint: PaymentEndpoint, operation: String, json: String? = null): JsonObject {
        val text = send(endpoint, json)
        val root = try { AppJson.parseToJsonElement(text) as? JsonObject } catch (_: IllegalArgumentException) {
            throw RuntimeException("${operation}失败，响应格式错误")
        }
        if (root == null || (root["success"] as? JsonPrimitive)?.content?.equals("true", ignoreCase = true) != true) {
            // 只转达加餐券选择的简短业务提示，不回显付款码响应或整段报文。
            val reason = if (endpoint == PaymentEndpoint.SELECTION) {
                (root?.get("msg") as? JsonPrimitive)?.content?.trim()
                    ?.takeIf { it.length in 1..120 && it.all { c -> c in '一'..'龥' || c in " ，。！？、：（）" } }
            } else null
            throw RuntimeException("${operation}失败" + (reason?.let { "：$it" } ?: ""))
        }
        return root
    }

    override suspend fun getBarCode(): String {
        val root = read(PaymentEndpoint.CODE, "获取付款码")
        val data = root.obj("data")
            ?: throw RuntimeException("响应缺少 data 字段")
        val barCodeVo = data.obj("barCodeVo")
            ?: throw RuntimeException("响应缺少 barCodeVo 字段")
        val arr = barCodeVo.arr("barcode")
        if (arr == null || arr.size == 0) {
            throw RuntimeException("付款码数组为空")
        }
        return arr[0].safeString().takeIf { it.isNotEmpty() && it.all { c -> c in '0'..'9' } }
            ?: throw RuntimeException("付款码格式错误")
    }

    override suspend fun getVouchers(): List<PaymentVoucher> {
        val root = read(PaymentEndpoint.VOUCHERS, "获取可用加餐券")
        val data = root.arr("data") ?: return emptyList()
        return data.mapNotNull { element ->
            val obj = element.takeIf { it.isObject }?.jsonObject ?: return@mapNotNull null
            val id = obj.safeGet("showCardId").safeString()
            if (id.isBlank()) return@mapNotNull null
            PaymentVoucher(
                showCardId = id,
                voucherName = obj.safeGet("voucherName").safeString("加餐券"),
                typeName = obj.safeGet("typeName").safeString("加餐券"),
                amountFen = obj.safeGet("tranamt").safeLong(),
                endDate = obj.safeGet("endDate").safeString(),
                serverFlag = obj.safeGet("flag").safeString()
            )
        }
    }

    override suspend fun updateVoucherStatus(selectedIds: Collection<String>) {
        val arr = buildJsonArray {
            selectedIds.filter { it.isNotBlank() }.distinct().forEach { add(it) }
        }
        read(PaymentEndpoint.SELECTION, "更新加餐券选择", arr.toString())
    }
}
