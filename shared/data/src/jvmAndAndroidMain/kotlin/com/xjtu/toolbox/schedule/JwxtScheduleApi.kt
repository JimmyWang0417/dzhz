// l10n-ignore-file
package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.JwxtEndpoint
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import com.xjtu.toolbox.core.net.ScheduleRow
import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.Request

/** [term] 是不是一个学期号（`2026-2027-1`）。 */
fun isTermCode(term: String): Boolean = JwxtScheduleParser.isTermCode(term)

/**
 * **学生课表**（`wdkb` 应用）的取数与学期起点 —— 三端共用的一份（[JwxtScheduleSource] 的实现）。
 *
 * 平台仅绑定现有站点会话。课表与教材报表使用 [JwxtScheduleCore]。
 *
 * ## [rows] 与 [schedule] 的区别（**别混用**）
 *
 * [rows] 给的是**排课原样**：上游 `xskcb.do` 不反映调课/停课/补课，而 `:server` 的
 * `/api/jwxt/schedule` 端出去的就是它（契约面，逐字冻结）。[schedule] 才把
 * `xskcb/xsdkkc.do` 的记录经 [JwxtChanges] 合进去 —— Android 与桌面端的课表屏走的都是这一条。
 *
 * ## 返回值为什么是 `:core` 的那些类
 *
 * [ScheduleRow] / [TermStartData] 就在 `:core` 的 `core/net/JwxtSchedule.kt` 里，是**消费方
 * 解码用的同一个模型**（`CampusScheduleApi` 的 `rows.map { it.toCourseSlot() }` 吃的就是它）。
 * 端出去的行键名就是上游的键名（`KCM`/`SKJS`/…），这里再起一个模型只会多一份要同步的拼写。
 * [ExamItem] / [TextbookItem] 同理，已经住在 `:core/schedule`。
 *
 * @param site 教务站点会话（`:data` 的 [SiteSession]，`:server` 侧由 `ServeSession` 给出）。
 */
class JwxtScheduleApi(private val site: SiteSession) : JwxtScheduleSource {

    private val core = JwxtScheduleCore(transport = jwxtTransport(site))
    override fun termNames() = core.termNames()
    override fun termWeeksOf(term: String) = core.termWeeksOf(term)
    override suspend fun currentTerm() = core.currentTerm()
    override fun isConfirmedTerm(term: String) = core.isConfirmedTerm(term)
    override suspend fun schedule(term: String?) = core.schedule(term)
    override suspend fun changes(term: String) = core.changes(term)
    override suspend fun unscheduled(term: String) = core.unscheduled(term)
    override suspend fun courseCredits(term: String, codes: Collection<String>) = core.courseCredits(term, codes)

    /** 取数（`executeWithReAuth`：会话过期时站点层会先重认一次，与 `:app` 同一条缝）。 */
    private suspend fun execute(request: Request): String =
        site.executeQuery(request).use { response ->
            response.body?.string() ?: throw RuntimeException("空响应")
        }

    /** 整学期课表行（`wdkb` 的 `xskcb.do`）。 */
    suspend fun rows(term: String): List<ScheduleRow> {
        val request = Request.Builder()
            .url(JwxtEndpoint.COURSES.url)
            .post(FormBody.Builder().add("XNXQDM", term).build())
            .build()
        val rows = execute(request).safeParseJsonObject()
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

    /**
     * 学期起点：`XQKSRQ`（第 1 周周一）与 `ZZC`（总周数，含考试周）。
     *
     * `:core` [TermStartData] 的两个字段就这么来 —— `startDate` 是 `XQKSRQ` 的**日期那一段**
     * （上游给 `2026-09-14 00:00:00`，取前 10 个字符，与 `:app` 的 `split(" ")[0]` 同一个读法）。
     * `totalWeeks` 只在 `1..`[TermWeeks.MAX_REASONABLE] 里才算数，否则是 0（[TermStartData] 的
     * 默认值 —— 上游偶发给 `0` 或一个荒唐的大数，拿它画周次条会画到天上）。顺带记进
     * [termWeeksOf] 的缓存（`saveTermStart` 与桌面小组件都要这一格）。
     *
     * 上游没给 `XQKSRQ` 时**抛错**而不是编一个日期：课表的「今天是第几周」全靠这一天。
     *
     * @param term 学期号；形状不对（[isTermCode] 为假）直接抛 —— `:server` 在更外层已经判过 400。
     *
     * ⚠️ **serve 模式契约面**（`:server` 的 `/api/jwxt/term-start` 直接调它）：参数、返回类型、
     * 抛错条件全部冻结。
     */
    override suspend fun termStart(term: String): TermStartData = core.termStart(term)
    override suspend fun examSchedule(term: String?) = core.examSchedule(term)

    override suspend fun termList(): List<String> = try {
        core.termList()
    } catch (e: CancellationException) {
        throw e
    } catch (e: com.xjtu.toolbox.auth.AccountSwitchedException) {
        throw e
    } catch (_: Exception) {
        core.recentTerms()
    }

    override suspend fun textbooks(studentId: String, term: String?) = core.textbooks(studentId, term)
}
