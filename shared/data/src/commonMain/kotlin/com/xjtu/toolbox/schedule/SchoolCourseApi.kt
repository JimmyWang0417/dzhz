package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.FormBody
import okhttp3.Request
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 全校课表的 SiteSession 入口，供 Android、桌面和其他 JVM 调用方使用。 */
class SchoolCourseApi(site: SiteSession) {
    internal val core = SchoolCourseApiCore { url, form, headers ->
        val request = Request.Builder().url(url).apply {
            headers.forEach { (name, value) -> header(name, value) }
            if (form != null) {
                val body = FormBody.Builder().apply {
                    form.forEach { (name, value) -> add(name, value) }
                }.build()
                post(body)
            }
        }.build()
        withContext(Dispatchers.IO) {
            site.executeWithReAuth(request).use { response ->
                if (form == null) "" else response.body?.string().orEmpty()
            }
        }
    }

    suspend fun getCurrentTerm(): String = core.getCurrentTerm()

    suspend fun getTermList(): List<TermOption> = core.getTermList()

    suspend fun getDepartments(): List<DepartmentOption> = core.getDepartments()

    suspend fun queryCourses(
        termCode: String,
        courseName: String? = null,
        courseCode: String? = null,
        teacher: String? = null,
        departmentCode: String? = null,
        className: String? = null,
        campusCode: String? = null,
        isPublicElective: Boolean? = null,
        electiveCategoryCode: String? = null,
        weekday: Int? = null,
        startSection: Int? = null,
        endSection: Int? = null,
        pageSize: Int = 20,
        pageNumber: Int = 1,
    ): SchoolCourseResult = core.queryCourses(
        termCode = termCode,
        courseName = courseName,
        courseCode = courseCode,
        teacher = teacher,
        departmentCode = departmentCode,
        className = className,
        campusCode = campusCode,
        isPublicElective = isPublicElective,
        electiveCategoryCode = electiveCategoryCode,
        weekday = weekday,
        startSection = startSection,
        endSection = endSection,
        pageSize = pageSize,
        pageNumber = pageNumber,
    )
}
