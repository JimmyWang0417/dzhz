package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.card.*
import com.xjtu.toolbox.jwapp.*
import com.xjtu.toolbox.util.*
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Avoid echoing HTML login pages or snippets of the user's data in errors. */
internal fun String.phoneResponse(service: String): JsonObject {
    if (trimStart().startsWith('<')) throw Expired()
    val root = runCatching { AppJson.parseToJsonElement(this).jsonObject }.getOrNull()
        ?: error("${service}返回的数据格式异常，请稍后重试")
    if (root["code"].safeInt() in setOf(401, 403)) throw Expired()
    return root
}

/** Use the same protected JWXT page and SFYX selection as CjcxApi. */
class PhoneScores(private val http: Transport) : JwappScoreSource {
    override val canFetchScoreDetail = false

    override suspend fun getScoreDetail(courseId: String): ScoreDetail =
        throw NoScoreDetailException("教务成绩查询不提供移动教务分项明细")

    override suspend fun getGrade(termCode: String?): List<TermScore> {
        val base = "$JW/cjcx"
        http.request("$base/*default/index.do", null)
        val query = encodeUrlComponent("""[{"name":"SFYX","caption":"是否有效","linkOpt":"AND","builderList":"cbl_m_List","builder":"m_value_equal","value":"1","value_display":"是"}]""")
        val terms = linkedMapOf<String, String>()
        val scores = mutableListOf<ScoreItem>()
        var total: Int? = null
        for (page in 1..50) {
            val response = http.request("$base/modules/cjcx/xscjcx.do", "querySetting=$query&pageSize=100&pageNumber=$page")
                .phoneResponse("教务系统")
            check(response["code"].safeString() == "0") { "教务成绩查询失败，请重新登录教务系统" }
            val data = response.requireObj("datas").requireObj("xscjcx")
            val count = data["totalSize"].safeIntOrNull() ?: error("成绩记录总数缺失")
            check(count >= 0 && (total == null || total == count)) { "成绩数据发生变化，请重试" }
            total = count
            val rows = data.requireArr("rows")
            for (item in rows) {
                val row = item.jsonObject
                val term = row["XNXQDM"].safeString().trim()
                val name = row["KCM"].safeString().trim()
                check(term.isNotBlank() && name.isNotBlank()) { "教务成绩缺少学期或课程名" }
                terms[term] = row["XNXQDM_DISPLAY"].safeString().ifBlank { term }
                val number = row["KCH"].safeString()
                val grade = row["ZCJ"].safeString()
                scores += ScoreItem(
                    id = row["WID"].safeString().ifBlank { "$term-$number-${row["JXBID"].safeString()}-${scores.size}" },
                    termCode = term,
                    courseName = name,
                    score = row["DJCJMC"].safeString().ifBlank { grade },
                    scoreValue = grade.toDoubleOrNull(),
                    passFlag = row["SFJG"].safeString() == "1",
                    coursePoint = row["XF"].safeDouble(),
                    examType = row["KSLXDM_DISPLAY"].safeString(),
                    examProp = row["CXCKDM_DISPLAY"].safeString(),
                    gpa = row["XFJD"].safeDoubleOrNull(),
                    courseCategory = row["KCLBDM_DISPLAY"].safeStringOrNull(),
                    courseCode = number.takeIf { it.isNotBlank() },
                )
            }
            if (scores.size >= count || rows.isEmpty()) break
        }
        check(scores.size == total) { "未能完整获取成绩，请稍后重试" }
        return scores.groupBy { it.termCode }
            .filterKeys { termCode.isNullOrBlank() || termCode == "*" || termCode == it }
            .map { (code, items) -> TermScore(code, terms.getValue(code), items) }
            .sortedByDescending { it.termCode }
            .withPreciseScores(null) // Also applies shared CORE/GNED classification.
    }
}

class PhoneCard(private val http: Transport) : CampusCardSource {
    private suspend fun data(path: String, op: String): JsonObject {
        val text = http.request("$CARD/$path", null)
        if (CampusCardContract.looksLikeMobileRequired(text)) error("请在校园卡移动端页面完成登录")
        if (CampusCardContract.isAuthFailureBody(text)) throw Expired()
        val root = text.phoneResponse(op)
        CampusCardContract.requireSuccess(root, op)
        return CampusCardContract.requireDataObject(root, op)
    }

    override suspend fun card(): CardInfo = with(CampusCardContract) {
        val op = "查询校园卡"
        val data = data("berserker-app/ykt/tsm/queryCard?synAccessSource=h5", op)
        val card = requireArray(data, "card", op).firstOrNull() as? JsonObject ?: error("没有可用的校园卡")
        // Name/ID are optional. The balance screen remains usable during profile outages.
        val profile = try {
            this@PhoneCard.data("berserker-base/user?synAccessSource=h5", "校园卡资料")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Expired) {
            throw e
        } catch (_: Exception) {
            null
        }
        val expiry = card["expdate"].safeString()
        CardInfo(
            account = profile?.get("cardAccount").safeString(),
            name = profile?.get("name").safeString(),
            studentNo = profile?.get("sno").safeString(),
            balance = requireLong(card["elec_accamt"], "余额", op) / 100.0,
            pendingAmount = requireLong(card["unsettle_amount"], "未结算金额", op) / 100.0,
            lostFlag = card["barflag"].safeInt() == 1,
            frozenFlag = card["freezeflag"].safeInt() == 1,
            expireDate = if (expiry.length == 8) "${expiry.take(4)}-${expiry.substring(4, 6)}-${expiry.takeLast(2)}" else expiry,
            cardType = card["cardname"].safeString().trim(),
        )
    }

    override suspend fun transactions(
        from: LocalDate,
        to: LocalDate,
        page: Int,
        pageSize: Int,
    ): Pair<Int, List<Transaction>> = with(CampusCardContract) {
        require(page > 0 && pageSize > 0 && from <= to) { "请检查校园卡查询日期和分页参数" }
        val op = "查询校园卡流水"
        val result = data("berserker-search/search/personal/turnover?size=$pageSize&current=$page" +
            "&timeFrom=$from&timeTo=$to&synAccessSource=h5", op)
        val total = requireLong(result["total"], "流水总数", op)
        check(total in 0L..Int.MAX_VALUE.toLong()) { "校园卡流水总数异常" }
        val rows = requireArray(result, "records", op).map { item ->
            val row = item.jsonObject
            val desc = row["resume"].safeString().trim()
            val type = row["turnoverType"].safeString().trim()
            val cents = signedAmountCents(
                requireLong(row["tranamt"], "流水金额", op), type, row["icon"].safeString(),
                typeFromOf(row["typeFrom"]), row["toAccount"].safeString().toLongOrNull(),
                row["fromAccount"].safeString().trim().toLongOrNull(),
            )
            Transaction(
                time = row["jndatetimeStr"].safeString(),
                merchant = row["toMerchant"].safeString().trim().ifBlank { merchantFromResume(desc) },
                amount = cents / 100.0,
                balance = requireLong(row["cardBalance"], "流水余额", op) / 100.0,
                type = type,
                description = desc,
            )
        }
        check(rows.size <= total) { "校园卡流水条数超过总数" }
        total.toInt() to rows
    }

    // Session IDs are transient. Never persist a user's transactions under a reusable file name.
    private val lock = Mutex()
    private var cached: CampusCardSnapshot? = null
    private var owner: String? = null
    private var epoch = -1L

    private fun current(accountId: String?): CampusCardSnapshot? =
        cached?.takeIf { owner == accountId && epoch == AccountContext.switchEpoch }

    override suspend fun snapshot(from: LocalDate, to: LocalDate, accountId: String?): CampusCardSnapshot? =
        lock.withLock {
            val saved = current(accountId) ?: return@withLock null
            saved.copy(transactions = saved.transactions.filter { it.time.take(10) in from.toString()..to.toString() })
        }

    override suspend fun persistCard(card: CardInfo, accountId: String?) {
        lock.withLock {
            cached = current(accountId)?.copy(cardInfo = card)
                ?: CampusCardSnapshot(cardInfo = card, savedAt = Clock.System.now().toEpochMilliseconds())
            owner = accountId
            epoch = AccountContext.switchEpoch
        }
    }

    override suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String?,
    ) {
        lock.withLock {
            cached = CampusCardSnapshot(card, transactions.toList(), from.toString(), to.toString(),
                Clock.System.now().toEpochMilliseconds(), transactionsComplete = true)
            owner = accountId
            epoch = AccountContext.switchEpoch
        }
    }
}
