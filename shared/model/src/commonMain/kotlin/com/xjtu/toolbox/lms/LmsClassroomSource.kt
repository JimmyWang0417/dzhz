package com.xjtu.toolbox.lms

interface LmsClassroomSource {
    suspend fun currentRollcalls(courseId: Int): List<LmsClassroomItem>
    suspend fun rollcalls(courseId: Int): List<LmsClassroomItem>
    suspend fun ongoingInteractions(courseId: Int): List<LmsClassroomItem>
    suspend fun interactions(courseId: Int): List<LmsClassroomItem>
    suspend fun classroomQuizzes(courseId: Int): List<LmsClassroomItem>
    suspend fun interactionSubmission(activityId: Int): LmsInteractionSubmission?

    /** 仅由本人输入四位数字后明确点击提交。 */
    suspend fun answerNumberRollcall(target: LmsNumberRollcall, code: String): LmsRollcallResult
}

data class LmsClassroomItem(
    val title: String,
    val time: String? = null,
    val status: String? = null,
    val numberRollcall: LmsNumberRollcall? = null,
    val action: LmsClassroomAction? = null,
)

/** 课堂通知自身的 id 是字符串，跳转使用 payload 中的业务编号。 */
data class LmsClassroomAction(val type: String, val id: Int)

/** 只在当前页面持有，切换账号后不能沿用旧页面的签到。 */
data class LmsNumberRollcall(val courseId: Int, val id: Int, val studentId: Int)

enum class LmsRollcallResult { SUCCESS, WRONG_CODE, DEVICE_IN_USE, EXPIRED, ALREADY_ANSWERED, UNKNOWN }
