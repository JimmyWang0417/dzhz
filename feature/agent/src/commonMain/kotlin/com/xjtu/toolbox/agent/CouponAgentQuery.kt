package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.coupon.CouponFilter
import com.xjtu.toolbox.coupon.CouponPage
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.formatFixed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 只传入查券操作。模型和缓存不接收券码、批次标识或图片地址。 */
object CouponAgentQuery {
    private const val CACHE_KEY = "agent_coupons"

    private fun filtersFor(status: String?) = when (status?.trim()?.lowercase()) {
        null, "all", "全部" -> listOf(CouponFilter.AVAILABLE, CouponFilter.USABLE)
        "available", "可领取", "unclaimed" -> listOf(CouponFilter.AVAILABLE)
        "usable", "可用", "可使用" -> listOf(CouponFilter.USABLE)
        else -> null
    }

    private fun invalidStatus() = ToolReply.badValue("status", "all/available/usable")

    /** 在宿主准备登录前校验。对象、数组不能被宽松解析成省略筛选条件。 */
    internal suspend fun dispatch(args: JsonObject, read: suspend (String?) -> String): String {
        val raw = args["status"]
        if (raw == null || raw == JsonNull) return read(null)
        if (raw !is JsonPrimitive || !raw.isString || filtersFor(raw.content) == null) return invalidStatus()
        return read(raw.content)
    }

    suspend fun read(
        status: String?,
        cache: ScheduleCacheStore,
        query: suspend (CouponFilter, Int, Int) -> CouponPage,
        isCurrent: () -> Boolean = { true },
    ): String {
        suspend fun checkOwner() {
            currentCoroutineContext().ensureActive()
            checkSessionGuard()
            if (!isCurrent()) throw StaleSessionOperation()
        }
        checkOwner()
        val filters = filtersFor(status) ?: return invalidStatus()
        val scope = filters.joinToString(",") { it.name }
        val pages = try {
            filters.associateWith { filter ->
                checkOwner()
                query(filter, 1, 20).also { checkOwner() }
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            checkOwner()
            val stale = cache.previousAgentReply(CACHE_KEY, scope, "get_coupons")
            checkOwner()
            return stale
        }
        val text = buildString {
            pages[CouponFilter.AVAILABLE]?.records?.takeIf { it.isNotEmpty() }?.let { records ->
                append("可领取加餐券（${records.size}张）：\n")
                records.take(20).forEach { c ->
                    append("${c.voucherName}｜面额 ¥${formatFixed(c.amountYuan, 2)}｜${c.startDate}~${c.endDate}\n")
                }
            }
            pages[CouponFilter.USABLE]?.records?.takeIf { it.isNotEmpty() }?.let { records ->
                if (isNotEmpty()) append("\n")
                append("可使用加餐券（${records.size}张）：\n")
                records.take(20).forEach { c ->
                    append("${c.voucherName}｜${c.typeName}｜余额 ¥${formatFixed(c.leftAmountYuan, 2)}｜${c.startDate}~${c.endDate}\n")
                }
            }
        }.ifEmpty { ToolReply.empty("coupons") }
        checkOwner()
        cache.saveAgentReply(CACHE_KEY, scope, text)
        checkOwner()
        return text
    }
}
