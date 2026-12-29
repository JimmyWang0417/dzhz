package com.xjtu.toolbox.lms

interface LmsStudyStatsSource {
    suspend fun studentStats(courseId: Int): LmsStudyStats
    suspend fun myCompleteness(courseId: Int): String
}

/** 学堂的个人统计和课程平均使用相同的五项指标，缺失值与 0% 分开。 */
data class LmsStudyRatios(
    val attendance: String? = null,
    val homework: String? = null,
    val forum: String? = null,
    val interaction: String? = null,
    val exam: String? = null,
)

data class LmsStudyStats(
    val completeness: String? = null,
    val courseAverage: String? = null,
    val studentCount: Int? = null,
    val student: LmsStudyRatios = LmsStudyRatios(),
    val course: LmsStudyRatios = LmsStudyRatios(),
)

class UnknownStudyStats : IllegalStateException("无法识别学堂统计数据")
