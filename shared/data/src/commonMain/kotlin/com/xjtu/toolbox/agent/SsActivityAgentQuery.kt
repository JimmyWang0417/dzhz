package com.xjtu.toolbox.agent

import com.xjtu.toolbox.ss.SsActivity
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityDetail
import com.xjtu.toolbox.ss.SsMyApply

/** Only read endpoints are bound here. Registration and its confirmation card stay with the Android host. */
class SsActivityAgentQuery internal constructor(
    private val search: suspend (String, SsActivityApi.Order) -> List<SsActivity>,
    private val groupProof: suspend () -> List<SsActivity>,
    private val mine: suspend () -> List<SsMyApply>,
    private val detail: suspend (String) -> SsActivityDetail,
) {
    constructor(api: SsActivityApi) : this(
        { keyword, order -> api.list(keyword, order) },
        { api.groupProofCandidates() },
        { api.myApplies() },
        api::detail,
    )

    suspend fun query(action: String, keyword: String? = null, id: String? = null, order: String? = null): String {
        return when (action) {
            "group_proof" -> groupProof().take(20)
                .ifEmpty { return ToolReply.empty("group_proof_activities") }
                .joinToString("\n", "未结束的讲座、报告、分享类活动（逐个 detail 看能否报名）：\n") { ssActivityLine(it) }
            "search" -> search(keyword.orEmpty(), when (order) {
                "hot" -> SsActivityApi.Order.HOT
                "points" -> SsActivityApi.Order.POINTS
                else -> SsActivityApi.Order.TIME
            }).ifEmpty { return ToolReply.empty("activities") }.joinToString("\n") { ssActivityLine(it) }
            "mine" -> mine().ifEmpty { return ToolReply.empty("my_applies") }.joinToString("\n") {
                listOf("id ${it.activityId}", it.title, it.start, it.activityStatus, "审核 ${it.review}")
                    .filter { s -> s.isNotBlank() }.joinToString("｜")
            }
            "detail" -> {
                val hd = id?.trim()?.takeIf { it.isNotEmpty() } ?: return ToolReply.missing("id")
                ssActivityDetailText(detail(hd))
            }
            else -> ToolReply.badValue("action", "group_proof, search, detail, mine")
        }
    }

    private fun ssActivityLine(a: SsActivity) = listOf(
        "id ${a.id}", a.title, a.status.label, a.start, a.type, a.org, a.nature, a.ability,
        a.points.takeIf { it.isNotBlank() && it != "0" }?.let { "积分 $it" }.orEmpty(),
        "${a.participants} 人参与",
        if (a.likelyGroupProof) "讲座类，常可开集体活动证明" else "",
    ).filter { it.isNotBlank() }.joinToString("｜")

    private fun ssActivityDetailText(d: SsActivityDetail): String = buildString {
        append(ssActivityLine(d.base)).append('\n')
        if (d.place.isNotBlank()) append("地点：").append(d.place).append('\n')
        if (d.scope.isNotBlank()) append("范围：").append(d.scope).append('\n')
        if (d.needApply) {
            append("报名：").append(d.applyStart).append(" 至 ").append(d.applyEnd)
            d.quota?.let { append("，名额 ").append(it) }
            append("，").append(if (d.applied) "已报名" else d.applyBlocker(com.xjtu.toolbox.util.nowOnCampus()) ?: "现在可一键报名")
            append('\n')
        } else append("无需报名\n")
        if (d.pointsBreakdown.isNotBlank()) append("积分构成：").append(d.pointsBreakdown).append('\n')
        if (d.onsiteSignIn) append("需现场签到（在 App「活动报名」里输验证码）\n")
        val body = com.xjtu.toolbox.lms.htmlToPlainText(d.contentHtml).take(1500)
        if (body.isNotBlank()) append("正文：").append(body).append('\n')
        if (d.notice.isNotBlank()) append("须知：").append(d.notice.take(500))
    }.trimEnd()
}
