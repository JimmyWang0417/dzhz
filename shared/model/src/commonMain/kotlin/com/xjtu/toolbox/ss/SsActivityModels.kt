// l10n-ignore-file
package com.xjtu.toolbox.ss

import kotlinx.datetime.LocalDateTime

/** 活动列表里的一条。 */
@kotlinx.serialization.Serializable
data class SsActivity(
    val id: String,
    val title: String,
    val type: String,
    val org: String,
    val start: String,
    val end: String,
    val status: SsActivityStatus,
    val participants: Int,
    val points: String,
    val cover: String?,
    /** 课程性质（必修 / 选修）与素养能力类别：课外学分认定看这两项。 */
    val nature: String = "",
    val ability: String = "",
    /** 是否要报名；接口没给这个字段时为 null（不显示「无需报名」）。 */
    val needApply: Boolean? = null,
) {
    /** 讲座、报告、分享会一类：常能开集体活动证明，活动描述里多半不写。 */
    val likelyGroupProof: Boolean get() = GROUP_PROOF_WORDS.any { it in title }
}

/** 描述里出现即可确认的标签词；详情正文里也按这几个词高亮。 */
val EXPLICIT_TAG_WORDS = listOf("集体活动", "校级活动", "院级活动")

/** 集体活动证明的常见来源（#465）：按这些词搜名称。 */
val GROUP_PROOF_WORDS = listOf("讲座", "报告", "分享", "宣讲", "论坛", "沙龙", "交流会", "座谈")

enum class SsActivityStatus(val label: String) { UPCOMING("未开始"), ONGOING("进行中"), ENDED("已结束") }

/** 报名方式：一键报名在 App 里做，附件 / 团体报名跳网页。 */
enum class SsApplyMode { ONE_CLICK, ATTACHMENT, GROUP }

data class SsActivityDetail(
    val base: SsActivity,
    val contentHtml: String,
    val notice: String,
    val place: String,
    val needApply: Boolean,
    val applyMode: SsApplyMode,
    val applyStart: String,
    val applyEnd: String,
    val quota: Int?,
    val needReview: Boolean,
    val applied: Boolean,
    /** 与官方详情页同一判据：已报名、仍在报名期内、且不在签到期（或在签到期但还没签到）。 */
    val canCancel: Boolean,
    val onsiteSignIn: Boolean,
    /** 发布范围，如「院级活动」。 */
    val scope: String = "",
    /** 积分构成，如「浏览 1 · 报名 2 · 签到 5」。 */
    val pointsBreakdown: String = "",
    /** 正文 + 须知去掉 HTML 与空白后的文本（这几个字常被标签拆开）。 */
    val searchText: String = "",
    /** 签到要定位（SFDW）：人得在 [signSpot] 的 [signRadiusMeters] 米内，和官方页同一条规则。 */
    val locationRequired: Boolean = false,
    /** 签到点 (纬度, 经度)，来自 DDXX；解析不出时为 null。 */
    val signSpot: Pair<Double, Double>? = null,
    val signRadiusMeters: Int? = null,
) {
    /**
     * 描述里明写的「集体活动 / 校级活动 / 院级活动」（区别于按标题猜的 [SsActivity.likelyGroupProof]）。
     * 只认正文和须知：发布范围（谁主办）不等于活动能算哪一级。
     */
    val explicitTags: List<String> get() = EXPLICIT_TAG_WORDS.filter { it in searchText }

    /** 现在能不能报名；不能时给出原因（小岱报名前也走这一道）。 */
    fun applyBlocker(now: LocalDateTime): String? = when {
        !needApply -> "这个活动不用报名"
        applied -> "已经报过名了"
        base.status == SsActivityStatus.ENDED -> "活动已结束"
        parseSsTime(applyStart)?.let { now < it } == true -> "报名还没开始（$applyStart 开始）"
        parseSsTime(applyEnd)?.let { now > it } == true -> "报名已截止（$applyEnd 截止）"
        applyMode != SsApplyMode.ONE_CLICK -> "这个活动要${if (applyMode == SsApplyMode.GROUP) "团体" else "上传附件"}报名，请到网页里报"
        else -> null
    }
}

/** 我的报名里的一条。 */
@kotlinx.serialization.Serializable
data class SsMyApply(
    val activityId: String, val title: String, val review: String, val activityStatus: String, val start: String,
    val cover: String? = null,
)

/** 「2026-11-20 08:00(:00)」→ 时间；认不出给 null。 */
fun parseSsTime(text: String): LocalDateTime? {
    val d = Regex("""(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T](\d{1,2}):(\d{2}))?""").find(text)?.groupValues ?: return null
    return runCatching {
        LocalDateTime(d[1].toInt(), d[2].toInt(), d[3].toInt(), d[4].ifEmpty { "0" }.toInt(), d[5].ifEmpty { "0" }.toInt())
    }.getOrNull()
}
