package com.xjtu.toolbox.lms

/** 互动教材中本人的作答快照。一次作答可能只完成了视频中的部分题目。 */
data class LmsInteractionSubmission(
    val finished: Boolean,
    val valid: Boolean? = null,
    val score: Double? = null,
    val recordedAt: String? = null,
    val answeredCount: Int? = null,
    val subjectCount: Int? = null,
    val answers: List<LmsInteractionAnswer> = emptyList(),
    val answeredSubjectIds: Set<Int>? = null,
)

data class LmsInteractionAnswer(val question: String, val choices: List<String>)

/** 题目由校方播放器在相应时间点触发。这里只展示规则与进度。 */
data class LmsInteractionMaterial(
    val subjectCount: Int? = null,
    val repeatAnswer: Boolean? = null,
    val requiresCorrectAnswer: Boolean? = null,
    val groups: List<LmsInteractionGroup> = emptyList(),
)

data class LmsInteractionGroup(val timestamp: String, val subjectIds: List<Int>) {
    /** 无记录表示尚未作答。记录已失效或答案格式不明时，无法确认进度。 */
    fun answeredCount(record: LmsInteractionSubmission?): Int? {
        if (record == null) return 0
        if (record.valid == false) return null
        val answered = record.answeredSubjectIds ?: return null
        return subjectIds.count { it in answered }
    }
}
