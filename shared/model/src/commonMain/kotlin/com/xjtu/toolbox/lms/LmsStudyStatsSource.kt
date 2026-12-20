package com.xjtu.toolbox.lms

interface LmsStudyStatsSource {
    suspend fun studentStats(courseId: Int): LmsStudyStats
    suspend fun myCompleteness(courseId: Int): String
}

/** 学堂可能直接给出数字，也可能带百分号。保留原始单位，未返回的项目留空。 */
data class LmsStudyStats(
    val completeness: String? = null,
    val homeworkRatio: String? = null,
    val examRatio: String? = null,
    val courseAverage: String? = null,
    val studentCount: Int? = null,
)

class UnknownStudyStats : IllegalStateException("无法识别学堂统计数据")
