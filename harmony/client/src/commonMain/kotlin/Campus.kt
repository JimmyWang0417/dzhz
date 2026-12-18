package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.*
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.*

const val JW = "https://jwxt.xjtu.edu.cn/jwapp/sys"
const val CARD = "https://ncard.xjtu.edu.cn"

fun interface Transport {
    /** null means GET, including an empty string means POST. */
    suspend fun request(url: String, form: String?): String
}

class Expired : Exception("登录态已失效"), com.xjtu.toolbox.error.SessionExpiredFailure

private fun String.asObject(): JsonObject {
    if (trimStart().startsWith("<")) throw Expired()
    val root = Json.parseToJsonElement(this).jsonObject
    if (root.str("code") in setOf("401", "403")) throw Expired()
    return root
}

private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
private fun termCode(input: String): String {
    require(JwxtScheduleParser.isTermCode(input))
    return input
}

class Teaching(private val http: Transport) : JwxtScheduleSource {
    private val cacheLock = Any()
    private val names = mutableMapOf<String, String>()
    private val weeks = mutableMapOf<String, Int>()
    private suspend fun post(path: String, form: String = "") = http.request("$JW/$path.do", form).asObject()

    override fun termNames() = synchronizedBlock(cacheLock) { names.toMap() }
    override fun termWeeksOf(term: String) = synchronizedBlock(cacheLock) { weeks[term] }

    override suspend fun currentTerm(): String {
        val term = JwxtScheduleParser.currentTerm(post("wdkb/modules/jshkcb/dqxnxq"))
            ?: return JwxtScheduleParser.termFromDate(todayOnCampus())
        val code = termCode(term.code)
        ScheduleTermStore.usableName(code, term.name)?.let { name ->
            synchronizedBlock(cacheLock) { names[code] = name }
        }
        return code
    }

    override suspend fun termList(): List<String> {
        http.request("$JW/kcbcx/*default/index.do", null)
        val root = post("kcbcx/modules/bjkcb/xnxqcx", "*order=-DM")
        val terms = JwxtScheduleParser.forSchedule(JwxtScheduleParser.termList(root))
        if (terms.isEmpty()) return JwxtScheduleParser.recentTerms(currentTerm())
        synchronizedBlock(cacheLock) {
            terms.forEach { t -> ScheduleTermStore.usableName(t.code, t.name)?.let { names[t.code] = it } }
        }
        return terms.map { it.code }
    }

    override suspend fun termStart(term: String): TermStartData {
        val code = termCode(term)
        val response = post("wdkb/modules/jshkcb/cxjcs", "XN=" + code.substringBeforeLast('-') +
            "&XQ=" + code.substringAfterLast('-'))
        val start = JwxtScheduleParser.termStart(response, code)
        if (start.totalWeeks > 0) synchronizedBlock(cacheLock) { weeks[code] = start.totalWeeks }
        return start
    }

    private suspend fun courseResponse(model: String, term: String): JsonObject {
        val root = post("wdkb/modules/xskcb/$model", "XNXQDM=" + termCode(term))
        root.requireObj("datas").requireObj(model).requireArr("rows")
        return root
    }

    private suspend fun changesFor(term: String) =
        JwxtScheduleParser.rawChanges(courseResponse("xsdkkc", term))

    override suspend fun changes(term: String) = JwxtChanges.apply(emptyList(), changesFor(term)).changes
    override suspend fun unscheduled(term: String) =
        JwxtScheduleParser.unscheduled(courseResponse("xswpkc", term))

    override suspend fun schedule(term: String?): SourceSchedule {
        val code = term ?: currentTerm()
        val base = JwxtScheduleParser.scheduleRows(courseResponse("xskcb", code))
        return JwxtChanges.apply(base, changesFor(code))
    }

    override suspend fun examSchedule(term: String?): List<ExamItem> {
        val root = post("studentWdksapApp/modules/wdksap/wdksap", "XNXQDM=" + termCode(term ?: currentTerm()) +
            "&*order=-KSRQ%2C-KSSJMS")
        root.requireObj("datas").requireObj("wdksap").requireArr("rows")
        return JwxtScheduleParser.exams(root)
    }

    override suspend fun textbooks(studentId: String, term: String?): List<TextbookItem> =
        throw UnsupportedOperationException("请在教材中心查询教材")
}

data class Line(val title: String, val detail: String)

suspend fun cardInfo(http: Transport): List<Line> {
    val root = http.request("$CARD/berserker-app/ykt/tsm/queryCard?synAccessSource=h5", null).asObject()
    return with(CampusCardContract) {
        requireSuccess(root, "校园卡")
        val cards = requireArray(requireDataObject(root, "校园卡"), "card", "校园卡")
        check(cards.isNotEmpty()) { "校园卡返回了空卡片数据" }
        cards.map {
            val card = it.jsonObject
            val balance = requireLong(card["elec_accamt"], "余额", "校园卡")
            val pending = requireLong(card["unsettle_amount"], "未结算金额", "校园卡")
            val state = when {
                card.str("barflag") == "1" -> "已挂失"
                card.str("freezeflag") == "1" -> "已冻结"
                else -> card.str("cardname")
            }
            Line("余额 ¥" + balance / 100.0, "$state   未结算 ¥" + pending / 100.0)
        }
    }
}

/** Avoid echoing HTML login pages or snippets of the user's data in errors. */
internal fun String.phoneResponse(service: String): JsonObject {
    if (trimStart().startsWith('<')) throw Expired()
    val root = runCatching { AppJson.parseToJsonElement(this).jsonObject }.getOrNull()
        ?: error("${service}返回的数据格式异常，请稍后重试")
    if (root["code"].safeInt() in setOf(401, 403)) throw Expired()
    return root
}

internal suspend fun Transport.lmsResponse(path: String, body: String?): JsonObject {
    val root = request("$LMS_SITE_URL/$path", body).phoneResponse("思源学堂")
    check(root["error"].safeString().isBlank() && root["errors"].isNull) {
        "思源学堂请求失败，请检查登录状态"
    }
    return root
}
