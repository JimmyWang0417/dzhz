package com.xjtu.toolbox.lms

import kotlinx.serialization.Serializable

/** 课件、录播与在线视频的小测索引。提交记录在用户展开时单独取。 */
@Serializable
data class LmsCoursewareQuiz(
    val id: Int,
    val title: String,
    val timeSeconds: Int? = null,
    val uploadReferenceId: Int? = null,
    val subjectCount: Int? = null,
    val submittedTimes: Int? = null,
    /** 未返回该字段时仍可按需查看提交记录。 */
    val hasSubmission: Boolean? = null,
)

@Serializable
data class LmsQuizSubmission(
    val submittedAt: String? = null,
    val score: Double? = null,
    val answer: String? = null,
    val submittedTimes: Int? = null,
    val submitLimit: Int? = null,
    val subjectAnswers: List<String> = emptyList(),
)

@Serializable
data class LmsUnplayedSegment(val startSeconds: Int, val endSeconds: Int)
