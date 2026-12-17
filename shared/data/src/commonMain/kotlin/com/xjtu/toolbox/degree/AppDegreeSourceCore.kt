package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import com.xjtu.toolbox.auth.CampusHttpError
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * 通过已验证的教务会话取文本。表单值由发送端编码，null 表示 GET，空 Map 表示空表单 POST。
 * 发送失败时抛出异常，并保留传输层的登录失效语义。
 */
fun interface DegreeJwxtRequest {
    suspend fun request(url: String, form: Map<String, String>?, headers: Map<String, String>): String
}

/** 培养方案、学业完成和全校方案检索。学号、姓名仅用于教务请求。 */
class AppDegreeSourceCore internal constructor(
    private val openJwxt: suspend () -> DegreeJwxtRequest,
    private val grades: suspend () -> List<DegreeGrade>,
    private val currentCourses: suspend () -> List<DegreeCurrentCourse>,
    private val legacyPlanPermissionFailure: (Exception) -> Boolean,
    private val traceFailure: (String, Exception) -> Unit,
    private val traceRoleChange: () -> Unit,
) : DegreeSource {

    constructor(
        request: DegreeJwxtRequest,
        grades: suspend () -> List<DegreeGrade>,
        currentCourses: suspend () -> List<DegreeCurrentCourse> = { emptyList() },
    ) : this({ request }, grades, currentCourses, { false }, { _, _ -> }, {})

    private data class Plan(
        val code: String,
        val name: String,
        val required: Double?,
        val grade: String?,
        val studentId: String,
        val studentName: String,
    )

    private suspend fun <T> traced(label: String, block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        traceFailure(label, e)
        throw e
    }

    private suspend fun post(
        site: DegreeJwxtRequest,
        app: String,
        path: String,
        form: Map<String, String> = emptyMap(),
    ): JsonObject = traced("POST ${path.substringAfterLast('/')}") {
        site.request("$BASE/$path", form, mapOf(
            "X-Requested-With" to "XMLHttpRequest",
            "Referer" to "$BASE/sys/$app/*default/index.do",
        )).parseDegreeJson()
    }

    /**
     * 移动教务登录可能把服务端身份切成「移动应用学生」；培养方案和学业完成需要「学生」身份。
     * 首页的 changeAppRole 切换全局身份，setJwCommonAppRole 设置应用身份。
     */
    private suspend fun enterApp(site: DegreeJwxtRequest, app: String) {
        val student = traced("GET currentUser") {
            val text = site.request("$BASE/sys/homeapp/api/home/currentUser.do", null, emptyMap())
            val groups = text.parseDegreeJson()["datas"]?.jsonObject?.get("userGroups") as? JsonArray
            groups?.map { it.jsonObject }?.firstOrNull { it["roleName"].safeStringOrNull() == "学生" }
        }
        val roleId = student?.get("roleId").safeStringOrNull()
        if (roleId != null && student?.get("currentRole")?.toString() != "true") {
            traceRoleChange()
            traced("POST changeAppRole(学生)") {
                site.request(
                    "$BASE/sys/homeapp/api/home/changeAppRole.do",
                    mapOf("appRole" to roleId),
                    mapOf("X-Requested-With" to "XMLHttpRequest"),
                )
            }
        }
        if (roleId != null) post(site, app, "sys/jwpubapp/pub/setJwCommonAppRole.do", mapOf("ROLEID" to roleId))
        traced("GET $app/index.do") {
            site.request("$BASE/sys/$app/*default/index.do", null, emptyMap())
        }
    }

    private fun String.parseDegreeJson(): JsonObject {
        if (isBlank()) error("服务器返回空数据")
        val trimmed = trimStart()
        if (trimmed.startsWith("<!DOCTYPE", ignoreCase = true) || trimmed.startsWith("<html", ignoreCase = true)) {
            error("服务器返回了网页而非数据，请稍后重试")
        }
        val parsed = try {
            AppJson.parseToJsonElement(this)
        } catch (_: SerializationException) {
            error("数据格式错误，无法解析")
        }
        return parsed as? JsonObject ?: error("服务器返回了非预期的数据格式")
    }

    private fun rows(root: JsonObject, module: String): List<JsonObject> {
        if (root["code"].safeStringOrNull() != "0") throw RuntimeException("教务接口 $module 返回异常")
        val module_ = root["datas"]?.jsonObject?.get(module)?.jsonObject
        return (module_?.get("rows") as? JsonArray).orEmpty().map { it.jsonObject }
    }

    private suspend fun plan(site: DegreeJwxtRequest): Plan {
        enterApp(site, PLAN_APP)
        val root = try {
            post(site, PLAN_APP, "sys/xsfacx/modules/pyfacxepg/grpyfacx.do")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // CampusSession 的 HTTP 错误没有单独的状态字段。匹配固定文案，避免把真正的会话失效误判为角色问题。
            if ((e is CampusHttpError && e.status == 403) || legacyPlanPermissionFailure(e)) {
                throw RuntimeException(PLAN_PERMISSION, e)
            }
            throw e
        }
        if (root["code"].safeStringOrNull() == "403") throw RuntimeException(PLAN_PERMISSION)
        val all = rows(root, "grpyfacx")
        // 辅修、微专业也在这里；第一版只看主修
        val row = all.firstOrNull { it["XDLXDM"].safeStringOrNull() == "01" } ?: all.firstOrNull()
            ?: throw RuntimeException("没有查到你的培养方案")
        return Plan(
            code = row["PYFADM"].safeStringOrNull().orEmpty(),
            name = row["PYFAMC"].safeStringOrNull().orEmpty(),
            required = row["ZSYQXF"].safeDoubleOrNull(),
            grade = row["XZNJ"].safeStringOrNull(),
            studentId = row["XH"].safeStringOrNull().orEmpty(),
            studentName = row["XM"].safeStringOrNull().orEmpty(),
        )
    }

    override suspend fun fetch(): DegreeRaw = traced("fetch") { fetchMine() }

    private suspend fun fetchMine(): DegreeRaw {
        val site = openJwxt()
        val plan = plan(site)
        val byPlan = mapOf("PYFADM" to plan.code)
        val groups = rows(post(site, PLAN_APP, "sys/jwpubapp/modules/pyfa/kzcx.do", byPlan), "kzcx")
        val courses = rows(post(site, PLAN_APP, "sys/jwpubapp/modules/pyfa/kzkccx.do", byPlan), "kzkccx")
        val notes = optional("方案说明") {
            val row = rows(post(site, PLAN_APP, "sys/jwpubapp/modules/pyfa/qxpyfacx.do", byPlan), "qxpyfacx").firstOrNull()
            listOf("KZZD1", "KZZD2", "FATS", "XDYQ").mapNotNull { row?.get(it).safeStringOrNull()?.takeIf { s -> s.isNotBlank() } }.joinToString("\n")
        }.orEmpty()
        val grades = optional("成绩") { grades() }
        return DegreeRaw(
            planCode = plan.code,
            planName = plan.name,
            required = plan.required,
            notes = notes,
            groups = groups,
            courses = courses,
            report = optional("完成报告") { report(site, plan) },
            grades = grades.orEmpty(),
            grade = plan.grade,
            currentCourses = optional("课表") { currentCourses() }.orEmpty(),
            gradesMissing = grades == null,
        )
    }

    override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage {
        val site = openJwxt()
        enterApp(site, CATALOG_APP)
        val setting = buildJsonArray {
            if (keyword.isNotEmpty()) {
                add(buildJsonArray {
                    add(buildJsonObject { put("name", "PYFAMC"); put("value", keyword); put("builder", "include"); put("linkOpt", "OR") })
                })
            }
            add(buildJsonObject { put("name", "NJDM"); put("linkOpt", "AND"); put("builder", "equal"); put("value", grade) })
            // 99 = 已发布；转专业只看主修
            add(buildJsonObject { put("name", "FAZTDM"); put("linkOpt", "AND"); put("builder", "equal"); put("value", "99") })
            add(buildJsonObject { put("name", "XDLXDM"); put("linkOpt", "AND"); put("builder", "equal"); put("value", "01") })
        }
        val root = post(site, CATALOG_APP, "sys/qxfacx/modules/pyfacxepg/qxpyfacxzl.do", mapOf(
            "querySetting" to setting.toString(),
            "*order" to "-NJDM,+DWDM,+ZYDM",
            "pageSize" to PLAN_PAGE_SIZE.toString(),
            "pageNumber" to "1",
        ))
        val total = root["datas"]?.jsonObject?.get("qxpyfacxzl")?.jsonObject?.get("totalSize").safeDoubleOrNull()?.toInt()
        val plans = rows(root, "qxpyfacxzl").mapNotNull { row ->
            val code = row["PYFADM"].safeStringOrNull() ?: return@mapNotNull null
            DegreePlanSummary(
                code = code,
                name = row["PYFAMC"].safeStringOrNull().orEmpty(),
                college = row["DWDM_DISPLAY"].safeStringOrNull().orEmpty(),
                grade = row["NJDM"].safeStringOrNull().orEmpty(),
            )
        }
        return DegreePlanPage(plans, total ?: plans.size)
    }

    override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw {
        val site = openJwxt()
        enterApp(site, CATALOG_APP)
        val byPlan = mapOf("PYFADM" to plan.code)
        val detail = optional("方案说明") { rows(post(site, CATALOG_APP, "sys/jwpubapp/modules/pyfa/qxpyfacx.do", byPlan), "qxpyfacx").firstOrNull() }
        return DegreeRaw(
            planCode = plan.code,
            planName = plan.name,
            required = detail?.get("ZSYQXF").safeDoubleOrNull(),
            notes = listOf("KZZD1", "KZZD2", "FATS", "XDYQ").mapNotNull { detail?.get(it).safeStringOrNull()?.takeIf { s -> s.isNotBlank() } }.joinToString("\n"),
            groups = rows(post(site, CATALOG_APP, "sys/jwpubapp/modules/pyfa/kzcx.do", byPlan), "kzcx"),
            courses = rows(post(site, CATALOG_APP, "sys/jwpubapp/modules/pyfa/kzkccx.do", byPlan), "kzkccx"),
            report = null,
            grades = optional("成绩") { grades() }.orEmpty(),
            grade = plan.grade,
            currentCourses = optional("课表") { currentCourses() }.orEmpty(),
        )
    }

    /** 参考数据拿不到不算失败：树还在，页面照样能看。 */
    private suspend fun <T> optional(what: String, block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "$what 取不到：${e.message}")
        traceFailure("可选项「$what」", e)
        null
    }

    private suspend fun report(site: DegreeJwxtRequest, plan: Plan): JsonObject? {
        enterApp(site, REPORT_APP)
        val param = buildJsonObject {
            put("fromPage", "grxyjcbg")
            put("XH", plan.studentId)
            put("XM", plan.studentName)
            put("PYFADM", plan.code)
            put("PYFAMC", plan.name)
            put("BYNJDM", "-")
            put("SCLBDM", CHECK_TYPE)
        }.toString()
        val root = post(site, REPORT_APP, "sys/xywccx/api/grbg/queryXyzhbx.do", mapOf("requestParamStr" to param))
        if (root["code"].safeStringOrNull() != "0") return null
        return root["data"] as? JsonObject
    }

    override suspend fun recalculate(): Boolean {
        val site = openJwxt()
        val plan = plan(site)
        enterApp(site, REPORT_APP)
        post(site, REPORT_APP, "sys/xywccx/modules/xywccx/bysc.do", mapOf(
            "PYFADM" to plan.code, "BYNJDM" to "-", "SCLBDM" to CHECK_TYPE, "XH" to plan.studentId,
        ))
        repeat(POLL_TIMES) {
            delay(POLL_INTERVAL_MS)
            val row = rows(post(site, REPORT_APP, "sys/xywccx/modules/xywccx/byscjd.do", mapOf("ZXJDKEY" to "BYSC_${plan.studentId}")), "byscjd").firstOrNull()
            val done = row?.get("YWCS").safeDoubleOrNull()
            val total = row?.get("ZS").safeDoubleOrNull()
            if (done != null && total != null && total > 0 && done >= total) return true
        }
        return false
    }

    internal companion object {
        const val TAG = "AppDegreeSource"
        const val BASE = "https://jwxt.xjtu.edu.cn/jwapp"
        const val PLAN_PERMISSION = "教务暂不让查培养方案：到网页版教务首页把身份切换成「学生」后再试"
        const val PLAN_APP = "xsfacx"
        const val REPORT_APP = "xywccx"
        const val CATALOG_APP = "qxfacx"
        const val PLAN_PAGE_SIZE = 40
        /** 抓包里页面固定传的检测类别。 */
        const val CHECK_TYPE = "04"
        const val POLL_TIMES = 30
        const val POLL_INTERVAL_MS = 2_000L
    }
}

internal fun List<TermScore>.degreeGrades(): List<DegreeGrade> = flatMap { term ->
    term.scoreList.map { s ->
        DegreeGrade(
            code = s.courseCode.orEmpty(),
            name = s.courseName,
            credit = s.coursePoint,
            score = s.score,
            passed = s.passFlag,
            gpa = s.gpa,
            term = s.termCode,
        )
    }
}
