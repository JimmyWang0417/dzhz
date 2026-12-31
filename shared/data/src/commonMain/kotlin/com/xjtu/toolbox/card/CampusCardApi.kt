// l10n-ignore-file
package com.xjtu.toolbox.card

import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.util.isNumber
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.longValue
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.auth.CampusCardLogin
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus

private const val TAG = "CampusCardApi"


class CampusCardApi(private val site: SiteChannel) {
    companion object {
        const val CARD_URL = "${CampusCardLogin.BASE_URL}/berserker-app/ykt/tsm/queryCard?synAccessSource=h5"
        const val TURNOVER_URL = "${CampusCardLogin.BASE_URL}/berserker-search/search/personal/turnover"

        fun turnoverUrl(startDate: LocalDate, endDate: LocalDate, page: Int, pageSize: Int): String {
            require(startDate <= endDate) { "请检查校园卡查询日期" }
            if (page <= 0 || pageSize <= 0) {
                throw RuntimeException("查询校园卡流水的分页参数必须为正数")
            }
            return "$TURNOVER_URL?size=$pageSize&current=$page&timeFrom=$startDate&timeTo=$endDate&synAccessSource=h5"
        }
    }

    private suspend fun get(url: String): String = site.read(CasRequest(url)).text

    suspend fun getCardInfo(): CardInfo {
        val responseBody = get(CARD_URL)
        Log.d(TAG, "getCardInfo: bodyLen=${responseBody.length}")
        if (CampusCardContract.looksLikeMobileRequired(responseBody)) {
            throw RuntimeException("查询校园卡要求使用移动端模式")
        }
        val root = try {
            responseBody.safeParseJsonObject()
        } catch (e: Exception) {
            throw RuntimeException("校园卡返回了异常数据，请稍后重试")
        }
        if (CampusCardContract.businessCode(root) == "401") {
            throw com.xjtu.toolbox.auth.AuthExpiredException("校园卡")
        }
        CampusCardContract.requireSuccess(root, "查询校园卡")
        val data = CampusCardContract.requireDataObject(root, "查询校园卡")
        val cardArr = CampusCardContract.requireArray(data, "card", "查询校园卡")
        if (cardArr.size == 0) throw RuntimeException("查询校园卡返回了空卡片数据")
        val cardEl = cardArr.get(0)
        if (!cardEl.isObject) throw RuntimeException("查询校园卡返回的卡片数据格式错误")
        val card = cardEl.jsonObject
        val elecAmt = CampusCardContract.requireLong(card.get("elec_accamt"), "余额", "查询校园卡")
        val unsettled = CampusCardContract.requireLong(card.get("unsettle_amount"), "未结算金额", "查询校园卡")

        return CardInfo(
            account = site.token("card_account").orEmpty(),
            name = site.token("user_name").orEmpty(),
            studentNo = site.token("student_no").orEmpty(),
            balance = elecAmt / 100.0,
            pendingAmount = unsettled / 100.0,
            lostFlag = card.get("barflag")?.intValue == 1,
            frozenFlag = card.get("freezeflag")?.intValue == 1,
            expireDate = formatExpDate(card.get("expdate")?.stringValue ?: ""),
            cardType = card.get("cardname")?.stringValue?.trim() ?: ""
        )
    }

    /** 获取交易流水（分页） */
    suspend fun getTransactions(
        // 日期参数是 kotlinx-datetime 的（:core 的屏与端口都用它）；默认值按学校时区的今天
        // （[todayOnCampus]，不跟运行机器的时区走），减三个月是日历减法。
        startDate: LocalDate = todayOnCampus().minus(3, DateTimeUnit.MONTH),
        endDate: LocalDate = todayOnCampus(),
        page: Int = 1,
        pageSize: Int = 30
    ): Pair<Int, List<Transaction>> {
        val url = turnoverUrl(startDate, endDate, page, pageSize)

        val responseBody = get(url)

        Log.d(TAG, "getTransactions: page=$page, bodyLen=${responseBody.length}")
        if (CampusCardContract.looksLikeMobileRequired(responseBody)) {
            throw RuntimeException("查询校园卡流水要求使用移动端模式")
        }

        val root = try {
            responseBody.safeParseJsonObject()
        } catch (e: Exception) {
            throw RuntimeException("交易记录返回了异常数据，请稍后重试")
        }
        if (CampusCardContract.businessCode(root) == "401") {
            throw com.xjtu.toolbox.auth.AuthExpiredException("校园卡")
        }
        CampusCardContract.requireSuccess(root, "查询校园卡流水")
        val data = CampusCardContract.requireDataObject(root, "查询校园卡流水")
        val total = CampusCardContract.requireLong(data.get("total"), "流水总数", "查询校园卡流水")
        if (total !in 0L..Int.MAX_VALUE.toLong()) throw RuntimeException("查询校园卡流水返回的流水总数格式错误")
        val records = CampusCardContract.requireArray(data, "records", "查询校园卡流水")

        val transactions = records.map { recEl ->
            if (!recEl.isObject) throw RuntimeException("查询校园卡流水返回的流水记录格式错误")
            val rec = recEl.jsonObject
            val tranAmt = CampusCardContract.requireLong(rec.get("tranamt"), "流水金额", "查询校园卡流水")
            val icon = rec.get("icon")?.stringValue ?: ""
            val turnoverType = rec.get("turnoverType")?.stringValue?.trim() ?: ""
            val resume = rec.get("resume")?.stringValue?.trim() ?: ""
            // takeIf 不能省：toMerchant 常常是空字符串而不是 null（扫码点餐、充值）。
            val merchant = rec.get("toMerchant")?.stringValue?.trim()?.takeIf { it.isNotBlank() }
                ?: merchantFromResume(resume)
            val typeFrom = CampusCardContract.typeFromOf(rec.get("typeFrom"))
            val toAccount = rec.get("toAccount")
                ?.takeIf { it.isPrimitive && it.jsonPrimitive.isNumber }?.longValue
            val fromAccount = rec.get("fromAccount")?.stringValue?.trim()?.toLongOrNull()
            Transaction(
                time = rec.get("jndatetimeStr")?.stringValue ?: "",
                merchant = merchant,
                amount = CampusCardContract.signedAmountCents(tranAmt, turnoverType, icon, typeFrom, toAccount, fromAccount) / 100.0,
                balance = CampusCardContract.requireLong(rec.get("cardBalance"), "流水余额", "查询校园卡流水") / 100.0,
                type = turnoverType,
                description = resume
            )
        }

        check(transactions.size <= total) { "校园卡流水条数超过总数" }
        return total.toInt() to transactions
    }

    private fun formatExpDate(raw: String): String {
        if (raw.length != 8) return raw
        return "${raw.substring(0, 4)}-${raw.substring(4, 6)}-${raw.substring(6, 8)}"
    }
}
