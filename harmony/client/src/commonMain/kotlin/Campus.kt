package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.calendar.*
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.emptyroom.RoomInfo
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.*
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.*

const val JW = "https://jwxt.xjtu.edu.cn/jwapp/sys"
const val LMS = "https://lms-new.xjtu.edu.cn"
const val CARD = "https://ncard.xjtu.edu.cn"
const val CALENDAR = "https://workflow.xjtu.edu.cn/selectpage/site/calendar/getData"
const val ROOMS = "https://gh-release.xjtutoolbox.com/?file=static/empty_room/"

fun interface Transport {
    /** null means GET, including an empty string means POST. */
    suspend fun request(url: String, form: String?): String
}

class Expired : Exception("请在学校页面完成登录后重试"), com.xjtu.toolbox.error.SessionExpiredFailure

private fun String.asObject(): JsonObject {
    if (trimStart().startsWith("<")) throw Expired()
    val root = Json.parseToJsonElement(this).jsonObject
    if (root.str("code") in setOf("401", "403")) throw Expired()
    return root
}

private fun JsonObject.str(name: String) = (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty().trim()
private fun JsonObject.num(name: String) = str(name).toIntOrNull() ?: error("缺少数字字段")
private fun JsonObject.rows(key: String) =
    getValue("datas").jsonObject.getValue(key).jsonObject.getValue("rows").jsonArray.map { it.jsonObject }

private fun termCode(input: String): String {
    require(input.matches(Regex("""\d{4}-\d{4}-\d{1,2}""")))
    return input
}

class Teaching(private val http: Transport) : JwxtScheduleSource {
    private val names = mutableMapOf<String, String>()
    private val weeks = mutableMapOf<String, Int>()
    private suspend fun post(path: String, form: String = "") = http.request("$JW/$path.do", form).asObject()

    override fun termNames() = names.toMap()
    override fun termWeeksOf(term: String) = weeks[term]

    override suspend fun currentTerm(): String {
        val row = post("wdkb/modules/jshkcb/dqxnxq").rows("dqxnxq").firstOrNull()
            ?: error("尚未配置学期")
        return termCode(row.str("DM")).also { names[it] = row.str("MC").ifBlank { it } }
    }

    override suspend fun termList(): List<String> {
        http.request("$JW/kcbcx/*default/index.do", null)
        val terms = post("kcbcx/modules/bjkcb/xnxqcx", "*order=-DM").rows("xnxqcx").associate { row ->
            val code = termCode(row.str("DM"))
            code to row.str("MC").ifBlank { code }
        }
        names.putAll(terms)
        return terms.keys.toList()
    }

    override suspend fun termStart(term: String): TermStartData {
        val code = termCode(term)
        val row = post("wdkb/modules/jshkcb/cxjcs", "XN=" + code.substringBeforeLast('-') +
            "&XQ=" + code.substringAfterLast('-')).rows("cxjcs").first()
        val start = LocalDate.parse(row.str("XQKSRQ").take(10))
        val n = row.str("ZZC").toIntOrNull()?.takeIf { it in 1..TermWeeks.MAX_REASONABLE } ?: 0
        weeks[code] = n
        return TermStartData(code, start.toString(), n)
    }

    private suspend fun courseRows(model: String, term: String) =
        post("wdkb/modules/xskcb/$model", "XNXQDM=" + termCode(term)).rows(model)

    private suspend fun changesFor(term: String) = courseRows("xsdkkc", term).mapNotNull(JwxtChange::of)
    override suspend fun changes(term: String) = JwxtChanges.apply(emptyList(), changesFor(term)).changes
    override suspend fun unscheduled(term: String) = courseRows("xswpkc", term).mapNotNull(UnscheduledCourse::of)

    override suspend fun schedule(term: String?): SourceSchedule {
        val code = term ?: currentTerm()
        val base = courseRows("xskcb", code).map { row ->
            JwxtRow(row.str("JXBID"), CourseItem(
                courseName = row.str("KCM"), teacher = row.str("SKJS"), location = row.str("JASMC"),
                weekBits = row.str("SKZC"), dayOfWeek = row.num("SKXQ"), startSection = row.num("KSJC"),
                endSection = row.num("JSJC"), courseCode = row.str("KCH"),
                courseType = row.str("KCXZMC").ifEmpty { row.str("KCXZDM_DISPLAY") },
            ))
        }
        return JwxtChanges.apply(base, changesFor(code))
    }

    override suspend fun examSchedule(term: String?): List<ExamItem> =
        post("studentWdksapApp/modules/wdksap/wdksap", "XNXQDM=" + termCode(term ?: currentTerm()) +
            "&*order=-KSRQ%2C-KSSJMS").rows("wdksap").map { row ->
            val date = row.str("KSRQ").take(10)
            ExamItem(
                row.str("KCM").ifBlank { row.str("KCMC").ifBlank { row.str("KCH") } }, row.str("KCH"),
                date, row.str("KSSJMS").removePrefix(date).trimStart(' ', '-'), row.str("JASMC"), row.str("ZWH")
            )
        }.sortedBy { it.examDate + it.examTime }

    override suspend fun textbooks(studentId: String, term: String?): List<TextbookItem> =
        throw UnsupportedOperationException("请在教材中心查询教材")

    suspend fun scores(): List<Line> {
        http.request("$JW/cjcx/*default/index.do", null)
        val condition = encodeUrlComponent("""[{"name":"SFYX","caption":"是否有效","linkOpt":"AND","builderList":"cbl_m_List","builder":"m_value_equal","value":"1","value_display":"是"}]""")
        val result = mutableListOf<Line>()
        for (page in 1..50) {
            val root = post("cjcx/modules/cjcx/xscjcx", "querySetting=$condition&pageSize=100&pageNumber=$page")
            check(root.str("code") == "0")
            val rows = root.rows("xscjcx")
            for (row in rows) {
                val grade = row.str("DJCJMC").ifBlank { row.str("ZCJ") }
                result += Line(row.str("KCM") + "   " + grade, row.str("XNXQDM") + "   学分 " +
                    row.str("XF") + "   绩点 " + row.str("XFJD"))
            }
            val total = root.getValue("datas").jsonObject.getValue("xscjcx").jsonObject.num("totalSize")
            if (result.size >= total || rows.size < 100) break
        }
        return result
    }
}

data class Line(val title: String, val detail: String)

class CalendarSource(private val http: Transport, private val prefs: KeyValueStore) : SchoolCalendarSource {
    override suspend fun terms(): List<SchoolTerm> {
        val raw = http.request(CALENDAR, null)
        return parseUpstreamSchoolCalendar(raw).also {
            check(it.isNotEmpty())
            prefs.putString("calendar", raw)
        }
    }
    override suspend fun cachedTerms() = prefs.getString("calendar")?.let(::parseUpstreamSchoolCalendar)
}

fun parseRooms(raw: String): List<RoomInfo> = buildList {
    for ((campus, buildings) in raw.asObject()) {
        for ((building, rooms) in (buildings as? JsonObject) ?: continue) {
            for ((name, value) in (rooms as? JsonObject) ?: continue) {
                val room = value as? JsonObject ?: continue
                val status = room["status"] as? JsonArray ?: continue
                if (name == "null" || name.isBlank() || status.isEmpty()) continue
                val periods = status.mapNotNull { (it as? JsonPrimitive)?.intOrNull }
                // Dropping just one bad value would shift all subsequent period numbers.
                if (periods.size != status.size) continue
                add(RoomInfo("$campus · $building · $name", room.str("size").toIntOrNull() ?: 0, periods))
            }
        }
    }
}.also { check(it.isNotEmpty()) }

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

suspend fun todos(http: Transport) =
    http.request("$LMS/api/todos?no-intercept=true", null).asObject().getValue("todo_list").jsonArray.map {
        val row = it.jsonObject
        Line(row.str("title"), row.str("course_name") + "  " + row.str("end_time"))
    }
