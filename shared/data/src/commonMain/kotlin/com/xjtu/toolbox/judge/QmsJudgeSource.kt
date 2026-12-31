// l10n-ignore-file
package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.SiteChannel

class QmsJudgeSource(site: SiteChannel) : JudgeSource<QmsQuestionnaire> {
    private val api = QmsJudgeApi(site)
    override val confirmText get() = "（主观题统一填写「${QmsJudgeApi.DEFAULT_COMMENT}」），确定继续？"
    override suspend fun load() = api.questionnaires()
    override fun card(q: QmsQuestionnaire) = JudgeCard(
        key = q.responseId,
        course = q.courseName,
        teacher = q.lecturers.joinToString("、").ifEmpty { "未知教师" },
        tag = listOf("期中", "期末", "过程").firstOrNull { it in q.planTitle }?.let { "${it}评教" } ?: "评教",
        deadline = q.deadline,
    )
    override suspend fun judge(q: QmsQuestionnaire) = api.submitBest(q)
    override val undo: suspend (QmsQuestionnaire) -> String? = { q -> api.recall(q); null }
}
