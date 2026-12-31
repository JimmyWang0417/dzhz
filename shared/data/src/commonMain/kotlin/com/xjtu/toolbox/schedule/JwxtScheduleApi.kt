// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.core.net.ScheduleRow
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonObject

private const val TAG = "JwxtScheduleApi"
private const val MAX_CREDIT_PAGES = 5

/** 保留重复隐藏字段，null 是 GET，空列表是空表单 POST。 */
internal fun interface JwxtTransport {
    suspend fun send(url: String, form: List<Pair<String, String>>?, headers: Map<String, String>): String

    fun courses() = SchoolCourseRequest { url, form, headers -> send(url, form?.toList(), headers) }
}

/** 教务课表、全校课程和教材报表共用。打开应用首页只为建立会话，正文不用。 */
internal fun jwxtTransport(site: SiteChannel) = JwxtTransport { url, form, headers ->
    val reply = site.read(CasRequest(url, headers, form))
    if (form == null && url.endsWith("/*default/index.do")) "" else reply.text
}

/** [term] 是不是一个学期号（`2026-2027-1`）。 */
fun isTermCode(term: String): Boolean = JwxtScheduleParser.isTermCode(term)

/**
 * 教务的学生课表、考试、学期与教材，各端共用。每个教务会话持有自己的学期快照。
 *
 * [rows] 给的是排课原样，不反映调课、停课、补课，网页服务端的 `/api/jwxt/schedule` 端出去的就是它；
 * [schedule] 才把调停课记录合进去，课表页走这一条。
 */
class JwxtScheduleApi internal constructor(
    private val today: () -> LocalDate = ::todayOnCampus,
    private val transport: JwxtTransport,
) : JwxtScheduleSource {
    constructor(site: SiteChannel) : this(transport = jwxtTransport(site))

    private val request = transport.courses()
    private val cacheLock = Any()
    private val names = mutableMapOf<String, String>()
    private val weeks = mutableMapOf<String, Int>()
    private var cachedTermCode: String? = null

    /** [cachedTermCode] 是哪天问到的：隔天重新问一次，App 一直开着跨了学期也能跟上。 */
    private var termCheckedOn: LocalDate? = null

    override fun termNames() = synchronizedBlock(cacheLock) { names.toMap() }
    override fun termWeeksOf(term: String) = synchronizedBlock(cacheLock) { weeks[term] }

    private suspend fun post(endpoint: JwxtEndpoint, form: Map<String, String>, headers: Map<String, String> = emptyMap()): JsonObject {
        val body = request.request(endpoint.url, form, headers)
        // 只有登录页才算登录失效；502、维护页也是网页，重新登录没用，下面会说「返回了网页而非数据」
        if (XJTULogin.isAuthFailureResponse(body)) throw AuthExpiredException("教务系统")
        val root = body.safeParseJsonObject()
        if (root["code"].safeString().trim() in setOf("401", "403")) throw AuthExpiredException("教务系统")
        return root
    }

    override suspend fun currentTerm(): String {
        val day = today()
        synchronizedBlock(cacheLock) { cachedTermCode.takeIf { termCheckedOn == day } }?.let { return it }
        val root = post(JwxtEndpoint.CURRENT_TERM, emptyMap(),
            mapOf("Accept" to "application/json, text/javascript, */*; q=0.01"))
        val term = JwxtScheduleParser.currentTerm(root) ?: return JwxtScheduleParser.termFromDate(day)
        require(JwxtScheduleParser.isTermCode(term.code))
        synchronizedBlock(cacheLock) {
            ScheduleTermStore.usableName(term.code, term.name)?.let { names[term.code] = it }
            cachedTermCode = term.code
            termCheckedOn = day
        }
        return term.code
    }

    override fun isConfirmedTerm(term: String) = synchronizedBlock(cacheLock) { cachedTermCode == term && termCheckedOn == today() }

    /** 学期列表。教务取不到时按日历推最近几个，页面照样能选。 */
    override suspend fun termList(): List<String> = try {
        fetchTermList()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (_: Exception) {
        recentTerms()
    }

    private suspend fun fetchTermList(): List<String> {
        val terms = JwxtScheduleParser.forSchedule(SchoolCourseApi(request).scheduleTerms())
        if (terms.isEmpty()) return recentTerms()
        synchronizedBlock(cacheLock) {
            terms.forEach { t -> ScheduleTermStore.usableName(t.code, t.name)?.let { names[t.code] = it } }
        }
        return terms.map { it.code }
    }

    /** 整学期课表行（`wdkb` 的 `xskcb.do`）。 */
    suspend fun rows(term: String): List<ScheduleRow> {
        val rows = request.request(JwxtEndpoint.COURSES.url, mapOf("XNXQDM" to term), emptyMap()).safeParseJsonObject()
            .obj("datas")?.obj("xskcb")?.arr("rows") ?: return emptyList()
        return rows.map { element ->
            val row = element.jsonObject
            ScheduleRow(
                courseName = row["KCM"].safeString(),
                teacher = row["SKJS"].safeString(),
                classroom = row["JASMC"].safeString(),
                dayOfWeek = row["SKXQ"].safeString(),
                startSection = row["KSJC"].safeString(),
                endSection = row["JSJC"].safeString(),
                weeksText = row["ZCMC"].safeString(),
                classId = row["JXBID"].safeString(),
            )
        }
    }

    internal suspend fun recentTerms(): List<String> {
        val code = try {
            currentTerm()
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountSwitchedException) {
            throw e
        } catch (_: Exception) {
            JwxtScheduleParser.termFromDate(todayOnCampus())
        }
        return JwxtScheduleParser.recentTerms(code)
    }

    override suspend fun termStart(term: String): TermStartData {
        val code = JwxtScheduleParser.requireTermCode(term)
        val root = post(JwxtEndpoint.TERM_START, mapOf("XN" to code.substringBeforeLast('-'), "XQ" to code.substringAfterLast('-')))
        val start = JwxtScheduleParser.termStart(root, code)
        if (start.totalWeeks > 0) synchronizedBlock(cacheLock) { weeks[code] = start.totalWeeks }
        return start
    }

    private suspend fun courseResponse(endpoint: JwxtEndpoint, term: String): JsonObject {
        require(JwxtScheduleParser.isTermCode(term))
        val model = endpoint.url.substringAfterLast('/').removeSuffix(".do")
        val root = post(endpoint, mapOf("XNXQDM" to term))
        root.requireObj("datas").requireObj(model).requireArr("rows")
        return root
    }

    override suspend fun schedule(term: String?): SourceSchedule = coroutineScope {
        val code = term ?: currentTerm()
        require(JwxtScheduleParser.isTermCode(code))
        val changes = async { rawChanges(code) }
        val rows = JwxtScheduleParser.scheduleRows(courseResponse(JwxtEndpoint.COURSES, code))
        val records = changes.await()
        JwxtChanges.apply(rows, records.orEmpty()).copy(changesMissing = records == null)
    }

    override suspend fun changes(term: String): List<ScheduleChangeEvent> {
        require(JwxtScheduleParser.isTermCode(term))
        return JwxtChanges.apply(emptyList(), rawChanges(term).orEmpty()).changes
    }

    override suspend fun unscheduled(term: String) =
        JwxtScheduleParser.unscheduled(courseResponse(JwxtEndpoint.UNSCHEDULED, term))

    override suspend fun examSchedule(term: String?): List<ExamItem> {
        val code = term ?: currentTerm()
        require(JwxtScheduleParser.isTermCode(code))
        val root = post(JwxtEndpoint.EXAMS,
            mapOf("XNXQDM" to code, "*order" to "-KSRQ,-KSSJMS"))
        root.requireObj("datas")
        return JwxtScheduleParser.exams(root)
    }

    override suspend fun textbooks(studentId: String, term: String?) =
        JwxtTextbookReport(transport).load(studentId, term ?: currentTerm())

    /**
     * 学分：课表接口（`xskcb.do`）的行里没有 `XF`，按课程号逐门去全校课程（`kcbcx` 的 `qxfbkccx.do`）查。
     * 一门查失败不影响别的，那门就不在结果里；同一会话共用一个 [SchoolCourseApi]（应用初始化只做一次）。
     */
    override suspend fun courseCredits(term: String, codes: Collection<String>): CreditLookup {
        val api = SchoolCourseApi(request)
        val credits = HashMap<String, Double>()
        val notFound = HashSet<String>()
        for (code in codes.distinct().filter { it.isNotBlank() }) {
            try {
                // 课程号条件是模糊匹配：包含这个号的别的课可能排在前面，翻页直到找到精确的那门或翻完
                var page = 1
                var found: Double? = null
                var matchedAny = false
                var completed = false
                while (true) {
                    val r = api.queryCourseRows(termCode = term, courseCode = code, pageSize = 50, pageNumber = page)
                    val matches = r.rows.mapNotNull { el ->
                        (el as? JsonObject)?.takeIf { it["KCH"].safeString() == code }
                    }
                    if (matches.isNotEmpty()) matchedAny = true
                    val parsed = matches.mapNotNull { parseCreditValue(it["XF"], it["XF_DISPLAY"]) }
                    val positive = parsed.firstOrNull { it > 0.0 }
                    if (positive != null) { found = positive; break }
                    if (found == null) found = parsed.firstOrNull()
                    if (page >= r.totalPages) { completed = true; break }
                    if (page >= MAX_CREDIT_PAGES) break
                    page++
                }
                // 0 学分也是确定的学分（不超过 1 学分的课不挡「成绩出齐」），但必须在翻完全部结果页后才能确认，
                // 避免达到分页上限提前停止时漏掉后续页的正学分记录并写入缓存；非法/缺失 XF 保持未知，不当成 0 学分。
                if (found != null && found > 0.0) {
                    credits[code] = found
                } else if (completed) {
                    if (found == 0.0) credits[code] = 0.0 else if (!matchedAny) notFound += code
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountSwitchedException) {
                throw e
            } catch (e: Exception) {
                // 请求失败：不算「查不到」，下次还能再查
                Log.w(TAG, "学分查询失败")
            }
        }
        return CreditLookup(credits, notFound)
    }

    /** 调停课记录。拿不到返回 null：课表照原样给，由调用方决定能不能用（见 [SourceSchedule.changesMissing]）。 */
    private suspend fun rawChanges(term: String): List<JwxtChange>? = try {
        JwxtScheduleParser.rawChanges(courseResponse(JwxtEndpoint.CHANGES, term))
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "调停课记录取不到，课表按原样给")
        null
    }
}
