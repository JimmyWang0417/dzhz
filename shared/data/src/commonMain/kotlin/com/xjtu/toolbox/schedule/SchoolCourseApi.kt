// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeDouble
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 通过当前教务会话发送请求并返回响应文本。表单值未编码，发送端负责表单编码。
 * [form] 为 null 时发送 GET，非 null 时发送表单 POST（包括空 Map）。
 * 预热 GET 的响应正文不会使用，发送端可以直接关闭正文并返回空串。
 */
fun interface SchoolCourseRequest {
    suspend fun request(url: String, form: Map<String, String>?, headers: Map<String, String>): String
}

private const val TAG = "SchoolCourseApi"

// ── 数据模型 ────────────────────────────────────────
//
// ⚠️ `SchoolCourse` 里人数/学时那几项现在是**可空**的（campus-api 不投影它们），
// 而 `safeInt/safeDouble` 对上游客端的缺字段是**给 0**、`safeString` 给空串 —— 这两条默认值
// 各有断言钉着（见 `SchoolCourseApiJvmTest`）。

// ── API ─────────────────────────────────────────────

/** 全校课表（开课任务级）的取数：`querySetting` 那个 JSON 数组、`qxfbkccx.do` 的 POST、 `/jwapp/code/` 下那张院系 id 表与 `kcbcx` 下那几个下拉数据源。 */
class SchoolCourseApi internal constructor(
    private val request: SchoolCourseRequest,
    private val today: () -> LocalDate,
) {
    internal constructor(request: SchoolCourseRequest) : this(request, { todayOnCampus() })
    constructor(site: SiteChannel) : this(jwxtTransport(site).courses())

    /** kcbcx 应用的基础 URL（与 wdkb 不同，是独立的应用） */
    private val kcbcxReferer = JwxtEndpoint.SCHOOL_INDEX.url
    private val xhrHeaders = mapOf(
        "Accept" to "application/json, text/javascript, */*; q=0.01",
        CasRequest.AJAX_HEADER,
        "Referer" to kcbcxReferer,
    )

    // ── 初始化：确保 kcbcx 应用已加载 ──

    private val initialization = Mutex()
    private var appInitialized = false

    /**
     * 确保应用会话就绪：先访问 kcbcx 首页让服务器初始化 session
     */
    private suspend fun ensureAppInitialized() = initialization.withLock {
        if (appInitialized) return@withLock
        try {
            request.request(kcbcxReferer, form = null, headers = mapOf("Accept" to "text/html"))
            appInitialized = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: AccountSwitchedException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "ensureAppInitialized failed", e)
        }
    }

    // ── 下拉选项查询 ──

    /** 获取当前学期 */
    suspend fun getCurrentTerm(): String {
        ensureAppInitialized()
        val body = kcbcxPost(JwxtEndpoint.SCHOOL_TERM.url)

        val json = body.safeParseJsonObject()
        val code = json.obj("datas")
            ?.obj("dqxnxq")
            ?.arr("rows")?.firstOrNull()?.jsonObject
            ?.get("DM")?.stringValue?.trim().orEmpty()
        if (code.isNotEmpty()) return code
        // 假期里教务可能没配「当前学期」（rows 是空数组）：按日期推算，与 JwxtScheduleApi.currentTerm 同一口径。
        // 之前对空数组 get(0) 越界，serve 的 /api/jwxt/term 和省略 term 的接口在假期全挂（#1025）
        val today = today()
        return JwxtScheduleParser.termFromDate(today)
            .also { Log.w("SchoolCourseApi", "教务未配置当前学期，按日期推算为 $it") }
    }

    /** 获取所有学期列表 */
    suspend fun getTermList(): List<TermOption> = JwxtScheduleParser.schoolCourseTerms(termResponse())

    internal suspend fun scheduleTerms(): List<TermOption> = JwxtScheduleParser.termList(termResponse())

    private suspend fun termResponse(): JsonObject {
        ensureAppInitialized()
        val body = kcbcxPost(
            JwxtEndpoint.SCHOOL_TERMS.url,
            mapOf("*order" to "-DM"),
        )

        return body.safeParseJsonObject()
    }

    /** 获取开课单位列表 */
    suspend fun getDepartments(): List<DepartmentOption> {
        ensureAppInitialized()
        // /jwapp/code/* 与空教室的校区字典同类：不带 kcbcx Referer + XHR 头时 rows 经常是空的。
        val body = kcbcxPost(JwxtEndpoint.DEPARTMENTS.url)

        val json = body.safeParseJsonObject()
        val rows = json.obj("datas")
            ?.obj("code")
            ?.arr("rows")
            ?: return emptyList()

        return rows.map { row ->
            val obj = row.jsonObject
            DepartmentOption(
                code = obj.get("id").stringValue,
                name = obj.get("name").stringValue
            )
        }.sortedBy { it.name }
    }

    // ── 核心查询 ──

    /**
     * 全校课程查询
     * @param termCode 学期代码，如 "2025-2026-2"
     * @param courseName 课程名（模糊匹配），null 不限
     * @param courseCode 课程号（模糊匹配），null 不限
     * @param teacher 上课教师（模糊匹配），null 不限
     * @param departmentCode 开课单位代码，null 不限
     * @param className 上课班级（模糊匹配），null 不限
     * @param campusCode 校区代码，null 不限
     * @param isPublicElective 是否校公选课，null 不限
     * @param electiveCategoryCode 校公选课类别代码，null 不限
     * @param weekday 星期几（1~7），null 不限
     * @param startSection 开始节次，null 不限
     * @param endSection 结束节次，null 不限
     * @param pageSize 每页条数
     * @param pageNumber 页码
     */
    internal data class RawCoursePage(val totalSize: Int, val pageSize: Int, val rows: JsonArray) {
        val totalPages: Int get() = if (totalSize <= 0 || pageSize <= 0) 0 else (totalSize + pageSize - 1) / pageSize
    }

    internal suspend fun queryCourseRows(
        termCode: String,
        courseName: String? = null,
        courseCode: String? = null,
        teacher: String? = null,
        departmentCode: String? = null,
        className: String? = null,
        campusCode: String? = null,
        isPublicElective: Boolean? = null,
        electiveCategoryCode: String? = null,
        weekday: Int? = null,
        startSection: Int? = null,
        endSection: Int? = null,
        pageSize: Int = 20,
        pageNumber: Int = 1,
    ): RawCoursePage {
        ensureAppInitialized()

        // 构建 querySetting JSON 数组
        val queryParts = mutableListOf<JsonElement>()

        // 用户输入的检索条件
        courseName?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("KCM", "课程名", "AND", "include", value))
        }
        courseCode?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("KCH", "课程号", "AND", "include", value))
        }
        teacher?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("SKJS", "上课教师", "AND", "include", value))
        }
        departmentCode?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("KKDWDM", "开课单位", "AND", "equal", value))
        }
        className?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("SKBJ", "上课班级", "AND", "include", value))
        }
        campusCode?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildCondition("XXXQDM", "学校校区", "AND", "equal", value))
        }
        isPublicElective?.let { value ->
            queryParts.add(buildCondition("SFXGXK", "是否校公选课", "AND", "equal", if (value) "1" else "0"))
        }
        electiveCategoryCode?.takeIf { it.isNotBlank() }?.let { value ->
            queryParts.add(buildConditionMValue("XGXKLBDM", "校公选课类别", "AND", value))
        }

        // 学期+任务状态（必选条件）
        val termGroup = buildJsonArray {
            add(buildSimpleCondition("XNXQDM", termCode, "and", "equal"))
            add(buildJsonArray {
                add(buildSimpleCondition("RWZTDM", "1", "and", "equal"))
                add(buildSimpleConditionNoValue("RWZTDM", "or", "isNull"))
            })
        }
        queryParts.add(termGroup)

        // 排序
        queryParts.add(buildOrderCondition("+KKDWDM,+KCH,+KXH"))

        val querySetting = JsonArray(queryParts).toString()

        // 构建请求
        val form = mapOf(
            "querySetting" to querySetting,
            "*order" to "+KKDWDM,+KCH,+KXH",
            "SKXQ" to (weekday?.toString() ?: ""),
            "KSJC" to (startSection?.toString() ?: ""),
            "JSJC" to (endSection?.toString() ?: ""),
            "pageSize" to pageSize.toString(),
            "pageNumber" to pageNumber.toString(),
        )

        val body = kcbcxPost(JwxtEndpoint.SCHOOL_COURSES.url, form)
        val json = body.safeParseJsonObject()

        val datas = json.obj("datas")
            ?.obj("qxfbkccx")

        val totalSize = datas?.get("totalSize")?.intValue ?: 0
        val rows = datas?.arr("rows") ?: JsonArray(emptyList())
        return RawCoursePage(totalSize, pageSize, rows)
    }

    suspend fun queryCourses(
        termCode: String,
        courseName: String? = null,
        courseCode: String? = null,
        teacher: String? = null,
        departmentCode: String? = null,
        className: String? = null,
        campusCode: String? = null,
        isPublicElective: Boolean? = null,
        electiveCategoryCode: String? = null,
        weekday: Int? = null,
        startSection: Int? = null,
        endSection: Int? = null,
        pageSize: Int = 20,
        pageNumber: Int = 1
    ): SchoolCourseResult {
        val raw = queryCourseRows(
            termCode = termCode,
            courseName = courseName,
            courseCode = courseCode,
            teacher = teacher,
            departmentCode = departmentCode,
            className = className,
            campusCode = campusCode,
            isPublicElective = isPublicElective,
            electiveCategoryCode = electiveCategoryCode,
            weekday = weekday,
            startSection = startSection,
            endSection = endSection,
            pageSize = pageSize,
            pageNumber = pageNumber,
        )
        val courses = raw.rows.map { row ->
            val obj = row.jsonObject
            SchoolCourse(
                courseCode = obj.get("KCH").safeString(),
                courseName = obj.get("KCM").safeString(),
                sectionNumber = obj.get("KXH").safeString(),
                teacher = obj.get("SKJS").safeString(),
                department = obj.get("KKDWDM_DISPLAY").safeString(),
                credit = parseCreditValue(obj["XF"], obj["XF_DISPLAY"]) ?: 0.0,
                totalHours = obj.get("XS").safeDouble(),
                lectureHours = obj.get("SKXS").safeDouble(),
                labHours = obj.get("SYXS").safeDouble(),
                practiceHours = obj.get("SJXS").safeDouble(),
                enrollCount = obj.get("XKZRS").safeInt(),
                capacity = obj.get("KRL").safeInt(),
                className = obj.get("SKBJ").safeString(),
                scheduleLocation = obj.get("YPSJDD").safeString(),
                campus = obj.get("XXXQDM_DISPLAY").safeString(),
                isPublicElective = obj.get("SFXGXK")?.stringValue == "1",
                electiveCategory = obj.get("XGXKLBDM_DISPLAY").safeString(),
                weeklyHours = obj.get("KNZXS").safeDouble(),
                maleEnrollCount = obj.get("NSXKRS").safeInt(),
                femaleEnrollCount = obj.get("NVSXKRS").safeInt(),
                teachingClassId = obj.get("JXBID").safeString(),
                termCode = obj.get("XNXQDM").safeString()
            )
        }

        return SchoolCourseResult(raw.totalSize, pageNumber, pageSize, courses)
    }

    // ── JSON 辅助构建 ──

    private fun buildCondition(
        name: String, caption: String, linkOpt: String, builder: String, value: String
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("caption", caption)
        put("linkOpt", linkOpt)
        put("builderList", "cbl_String")
        put("builder", builder)
        put("value", value)
    }

    private fun buildConditionMValue(
        name: String, caption: String, linkOpt: String, value: String
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("caption", caption)
        put("linkOpt", linkOpt)
        put("builderList", "cbl_m_List")
        put("builder", "m_value_equal")
        put("value", value)
    }

    private fun buildSimpleCondition(
        name: String, value: String, linkOpt: String, builder: String
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("value", value)
        put("linkOpt", linkOpt)
        put("builder", builder)
    }

    private fun buildSimpleConditionNoValue(
        name: String, linkOpt: String, builder: String
    ): JsonObject = buildJsonObject {
        put("name", name)
        put("linkOpt", linkOpt)
        put("builder", builder)
    }

    private fun buildOrderCondition(order: String): JsonObject = buildJsonObject {
        put("name", "*order")
        put("value", order)
        put("linkOpt", "AND")
        put("builder", "m_value_equal")
    }

    private suspend fun kcbcxPost(url: String, form: Map<String, String> = emptyMap()): String =
        request.request(url, form, xhrHeaders)
}
