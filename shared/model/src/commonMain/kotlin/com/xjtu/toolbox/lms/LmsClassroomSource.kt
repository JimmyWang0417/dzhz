package com.xjtu.toolbox.lms

interface LmsClassroomSource {
    suspend fun currentRollcalls(courseId: Int): List<LmsClassroomItem>
    suspend fun rollcalls(courseId: Int): List<LmsClassroomItem>
    suspend fun ongoingInteractions(courseId: Int): List<LmsClassroomItem>
    suspend fun interactions(courseId: Int): List<LmsClassroomItem>
    suspend fun classroomQuizzes(courseId: Int): List<LmsClassroomItem>
    suspend fun classroomQuizDetail(courseId: Int, activityId: Int): LmsClassroomQuizDetail
    suspend fun classroomQuizResult(courseId: Int, activityId: Int): LmsClassroomQuizResult?
    suspend fun interactionSubmission(activityId: Int): LmsInteractionSubmission?

    /** 只有能保证一次提交不被自动重发的宿主才提供，其他宿主打开学堂确认页。 */
    val submitNumberRollcall: (suspend (LmsNumberRollcall, String) -> LmsRollcallResult)? get() = null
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

/** 随堂测试的开放状态由教师控制。限时仅用于展示，不用于推断当前能否参与。 */
data class LmsClassroomQuizDetail(
    val title: String? = null,
    val status: String? = null,
    val startAt: String? = null,
    val finishAt: String? = null,
    val subjectCount: Int? = null,
    val timed: Boolean? = null,
    val durationSeconds: Int? = null,
    val controlledBySubject: Boolean? = null,
)

/** 仅保留本人得分和已作答数量，不传递题库、标准答案或试卷实例。 */
data class LmsClassroomQuizResult(val score: Double? = null, val answeredCount: Int? = null)

/** 只在当前页面持有，切换账号后不能沿用旧页面的签到。 */
data class LmsNumberRollcall(val courseId: Int, val id: Int, val studentId: Int)

enum class LmsRollcallResult { SUCCESS, WRONG_CODE, DEVICE_IN_USE, EXPIRED, ALREADY_ANSWERED, UNKNOWN }
