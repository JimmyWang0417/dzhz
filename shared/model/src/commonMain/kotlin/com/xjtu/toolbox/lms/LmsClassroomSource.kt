package com.xjtu.toolbox.lms

/** 我的签到和本课互动只读摘要。签到、答题由学生在学堂完成。 */
interface LmsClassroomSource {
    suspend fun rollcallOngoing(courseId: Int): Boolean
    suspend fun rollcalls(courseId: Int): List<LmsClassroomItem>
    suspend fun ongoingInteractions(courseId: Int): List<LmsClassroomItem>
    suspend fun interactions(courseId: Int): List<LmsClassroomItem>
}

data class LmsClassroomItem(
    val title: String,
    val time: String? = null,
    val status: String? = null,
)
