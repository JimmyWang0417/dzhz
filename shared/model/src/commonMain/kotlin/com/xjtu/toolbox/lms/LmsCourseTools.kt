package com.xjtu.toolbox.lms

/** 学生侧只读。只在选中课程、展开对应功能后请求，不发送问题或创建练习。 */
interface LmsCourseTools {
    suspend fun aiCapabilities(courseId: Int): List<String>
    suspend fun assistant(courseId: Int): String
    suspend fun nodes(courseId: Int): List<LmsToolEntry>
    suspend fun nodeDetail(id: Int): String
    suspend fun corrections(courseId: Int): List<LmsToolEntry>
    suspend fun subject(id: Int): String
    suspend fun notebook(id: Int): String
}

data class LmsToolEntry(val id: Int, val title: String, val notebookId: Int? = null)
