// l10n-ignore-file
package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.read
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * 学业进度，各端共用。
 *
 * @param openJwxt 登好教务，[openJwapp] 登好移动教务。
 * @param currentCourses 最近两个有课学期的课表。课表缓存在各端自己那层，拿不到也不影响其他。
 */
class AppDegreeSource internal constructor(
    private val openJwxt: suspend () -> SiteChannel,
    private val openJwapp: suspend () -> SiteChannel,
    private val trace: (String, Throwable?) -> Unit = { message, failure -> Log.w("Degree", message, failure) },
    currentCourses: suspend () -> List<DegreeCurrentCourse> = { emptyList() },
) : DegreeSource {
    private val core = AppDegreeSourceCore(
        openJwxt = {
            val site = openJwxt()
            DegreeJwxtRequest { url, form, headers ->
                // 除了查询只有「重新计算学业进度」，多算一次结果一样
                val reply = site.read(CasRequest(url, headers, form?.toList()))
                // 业务 POST（带应用 Referer）检查状态码；首页切身份和预热只看会话
                if (form != null && "Referer" in headers && !reply.isSuccessful) {
                    throw RuntimeException("教务接口 ${url.substringAfterLast('/')} HTTP ${reply.code}")
                }
                reply.text
            }
        },
        grades = { JwappApi(openJwapp()).getGrade(null).degreeGrades() },
        currentCourses = currentCourses,
        legacyPlanPermissionFailure = { it is AuthExpiredException },
        traceFailure = { label, e -> trace(label, e) },
        traceRoleChange = { trace("当前身份不是「学生」，切回去", null) },
    )

    suspend fun fetchHome(): DegreeHomeData = withContext(Dispatchers.IO) { core.fetchHome() }

    override suspend fun fetch(): DegreeRaw = withContext(Dispatchers.IO) { core.fetch() }

    override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage =
        withContext(Dispatchers.IO) { core.searchPlans(keyword, grade) }

    override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw =
        withContext(Dispatchers.IO) { core.fetchPlan(plan) }

    override suspend fun recalculate(): Boolean = withContext(Dispatchers.IO) { core.recalculate() }
}
