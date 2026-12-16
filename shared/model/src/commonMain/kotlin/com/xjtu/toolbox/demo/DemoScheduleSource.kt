package com.xjtu.toolbox.demo

import com.xjtu.toolbox.core.net.TermStartData
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleChangeEvent
import com.xjtu.toolbox.schedule.SourceSchedule
import com.xjtu.toolbox.schedule.TextbookItem
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.time.Clock

/** 课表使用固定的学期快照，示例考试日期以会话创建时的校园日期为基准。 */
class DemoScheduleSource(clock: Clock = Clock.System) : JwxtScheduleSource {
    private val today = todayOnCampus(clock)
    private val termStart = demoTermStart
    private val current = DEMO_CURRENT_TERM
    private val previous = "${termStart.year - 1}-${termStart.year}-2"
    private val terms = listOf(current, previous)

    private val previousCourses = listOf(
        course("DEMO-CS1", "程序设计基础", "陈清禾", "实验楼 C302", 2, 3),
        course("DEMO-MATH1", "高等数学Ⅰ", "林书砚", "主楼 A305", 4, 1),
    )

    override fun termNames(): Map<String, String> = terms.associateWith { term ->
        val semester = if (term.endsWith("-1")) "第一学期" else "第二学期"
        "${term.substringBeforeLast('-')}学年 $semester"
    }

    override fun termWeeksOf(term: String): Int? = when (term) {
        current -> DEMO_TERM_WEEKS
        previous -> PREVIOUS_TERM_WEEKS
        else -> null
    }
    override suspend fun currentTerm(): String = current
    override suspend fun termList(): List<String> = terms.toList()
    override suspend fun schedule(term: String?): SourceSchedule = SourceSchedule(courses = coursesOf(term))
    override suspend fun changes(term: String): List<ScheduleChangeEvent> = emptyList()

    override suspend fun termStart(term: String): TermStartData = when (term) {
        current -> TermStartData(term, termStart.toString(), DEMO_TERM_WEEKS)
        previous -> TermStartData(term, termStart.minus(26, DateTimeUnit.WEEK).toString(), PREVIOUS_TERM_WEEKS)
        else -> TermStartData(term = term)
    }

    override suspend fun examSchedule(term: String?): List<ExamItem> = examsOf(term)

    private fun examsOf(term: String?): List<ExamItem> = when (term ?: current) {
        current -> demoCurrentCourses.distinctBy { it.courseCode }.take(2).mapIndexed { index, course ->
            exam(course, if (index == 0) 2 else 5, if (index == 0) "08:30-10:30" else "14:00-16:00")
        }
        previous -> listOf(exam(previousCourses.first(), -70, "14:00-16:00"))
        else -> emptyList()
    }

    override val textbooksWithoutStudentId: Boolean get() = true
    override suspend fun textbooks(studentId: String, term: String?): List<TextbookItem> =
        coursesOf(term).distinctBy { it.courseCode }.take(3).map { course ->
            TextbookItem(
                courseName = course.courseName,
                courseCode = course.courseCode,
                textbookName = "${course.courseName}讲义",
                author = course.teacher,
                publisher = "示例教材编辑部",
                edition = "第 1 版",
            )
        }

    data class CurrentSchedule(
        val term: String,
        val start: kotlinx.datetime.LocalDate,
        val weeks: Int,
        val courses: List<CourseItem>,
        val exams: List<ExamItem>,
    )

    fun currentSchedule() = CurrentSchedule(current, termStart, DEMO_TERM_WEEKS, coursesOf(current), examsOf(current))

    private fun coursesOf(term: String?) = when (term ?: current) {
        current -> demoCurrentCourses.toList()
        previous -> previousCourses.toList()
        else -> emptyList()
    }

    private fun exam(course: CourseItem, daysFromToday: Int, time: String) = ExamItem(
        course.courseName, course.courseCode, today.plus(daysFromToday, DateTimeUnit.DAY).toString(),
        time, course.location, "07",
    )

    private fun course(code: String, name: String, teacher: String, room: String, day: Int, section: Int) = CourseItem(
        courseCode = code, courseName = name, teacher = teacher, location = "兴庆校区 $room",
        weekBits = "1".repeat(16), dayOfWeek = day, startSection = section, endSection = section + 1,
        courseType = "必修",
    )

    companion object {
        const val NAME = "小岱"
        const val STUDENT_ID = com.xjtu.toolbox.account.DEMO_STUDENT_ID
        private const val PREVIOUS_TERM_WEEKS = 20
    }
}
