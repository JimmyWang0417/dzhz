package com.xjtu.toolbox.lms

import kotlinx.serialization.Serializable

/** 录播与在线视频的小测索引。提交记录在用户展开时单独取。 */
@Serializable
data class LmsCoursewareQuiz(val id: Int, val title: String, val timeSeconds: Int? = null)

@Serializable
data class LmsQuizSubmission(
    val submittedAt: String? = null,
    val score: Double? = null,
    val answer: String? = null,
)

@Serializable
data class LmsUnplayedSegment(val startSeconds: Int, val endSeconds: Int)
