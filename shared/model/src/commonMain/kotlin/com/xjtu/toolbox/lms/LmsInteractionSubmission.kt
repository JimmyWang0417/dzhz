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
)

data class LmsInteractionAnswer(val question: String, val choices: List<String>)
