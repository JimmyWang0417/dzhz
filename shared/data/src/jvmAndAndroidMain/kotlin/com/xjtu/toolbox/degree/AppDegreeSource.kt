// l10n-ignore-file
package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.AuthTrace
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.executeQuery
import com.xjtu.toolbox.jwapp.JwappApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.Request

/** 使用 JVM 教务会话的学业进度入口。 */
class AppDegreeSource(
    private val sessionManager: SessionManager,
    /** 最近两个有课学期的课表。课表缓存在各端自己那层，拿不到也不影响其他。 */
    private val currentCourses: suspend () -> List<DegreeCurrentCourse> = { emptyList() },
) : DegreeSource {

    private val core = AppDegreeSourceCore(
        openJwxt = ::openJwxt,
        grades = ::grades,
        currentCourses = currentCourses,
        legacyPlanPermissionFailure = { it is AuthExpiredException },
        traceFailure = { label, e -> AuthTrace.error("[degree] $label", e) },
        traceRoleChange = { AuthTrace.write("INFO", "[degree] 当前身份不是「学生」，切回去") },
    )

    private suspend fun openJwxt(): DegreeJwxtRequest {
        val site = try {
            sessionManager.ensureSite(JWXT, silent = true)
        } catch (e: Exception) {
            if (e !is CancellationException) AuthTrace.error("[degree] ensureSite(jwxt, silent)", e)
            throw e
        }
        return DegreeJwxtRequest { url, form, headers ->
            val request = Request.Builder().url(url).apply {
                headers.forEach { (name, value) -> header(name, value) }
                if (form != null) {
                    post(FormBody.Builder().apply {
                        form.forEach { (name, value) -> add(name, value) }
                    }.build())
                }
            }.build()
            // 除了查询只有「重新计算学业进度」，多算一次结果一样
            site.executeQuery(request).use { response ->
                val text = response.body.string()
                // 业务 POST（带应用 Referer）沿用原来的 HTTP 检查。首页切身份和预热保持原会话行为。
                if (form != null && "Referer" in headers && !response.isSuccessful) {
                    throw RuntimeException("教务接口 ${url.substringAfterLast('/')} HTTP ${response.code}")
                }
                text
            }
        }
    }

    private suspend fun grades(): List<DegreeGrade> {
        val site = sessionManager.ensureSite(JWAPP, silent = true)
        return JwappApi(site).getGrade(null).degreeGrades()
    }

    suspend fun fetchHome(): DegreeHomeData = withContext(Dispatchers.IO) { core.fetchHome() }

    override suspend fun fetch(): DegreeRaw = withContext(Dispatchers.IO) { core.fetch() }

    override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage =
        withContext(Dispatchers.IO) { core.searchPlans(keyword, grade) }

    override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw =
        withContext(Dispatchers.IO) { core.fetchPlan(plan) }

    override suspend fun recalculate(): Boolean = withContext(Dispatchers.IO) { core.recalculate() }

    // 保留旧 JVM 类生成的常量字段，值与共享核心一致。
    private companion object {
        const val TAG = AppDegreeSourceCore.TAG
        const val BASE = AppDegreeSourceCore.BASE
        const val JWXT = "jwxt"
        const val JWAPP = "jwapp"
        const val PLAN_APP = AppDegreeSourceCore.PLAN_APP
        const val REPORT_APP = AppDegreeSourceCore.REPORT_APP
        const val CATALOG_APP = AppDegreeSourceCore.CATALOG_APP
        const val PLAN_PAGE_SIZE = AppDegreeSourceCore.PLAN_PAGE_SIZE
        const val CHECK_TYPE = AppDegreeSourceCore.CHECK_TYPE
        const val POLL_TIMES = AppDegreeSourceCore.POLL_TIMES
        const val POLL_INTERVAL_MS = AppDegreeSourceCore.POLL_INTERVAL_MS
    }
}
