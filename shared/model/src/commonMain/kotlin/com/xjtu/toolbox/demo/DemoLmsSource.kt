package com.xjtu.toolbox.demo

import com.xjtu.toolbox.lms.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class DemoLmsSource(private val clock: Clock) : LmsSource {
    private data class Course(val name: String, val code: String, val credit: String, val topic: String)

    private val fixtures = listOf(
        Course("高等数学I-1", "202620271MATH29410707", "6.5", "导数与微分"),
        Course("国防教育", "202620271MILI10055413", "2.0", "国防教育概论"),
        Course("体育-1", "202620271PHED109050128", "0.5", "羽毛球步法"),
        Course("线性代数与解析几何I", "202620271MATH29810709", "4.0", "向量空间"),
        Course("通用学术英语", "202620271ENGL20301206", "2.0", "学术摘要"),
        Course("大学生思想文化素养", "202620271MLMD10151464", "2.0", "校园文化"),
        Course("程序设计基础", "202620271COMP30020503", "3.0", "数组与函数"),
        Course("人工智能基础与应用I", "202620271CORE10029901", "2.0", "机器学习概论"),
        Course("互联网技术与应用", "202620271GNED10062702", "2.0", "网络分层"),
        Course("军训", "202620271MILI10065453", "2.0", "训练总结"),
    )
    private val start = clock.now()
    private val courses = fixtures.mapIndexed { index, course ->
        val teachers = demoCurrentCourses.filter { it.courseName == course.name }
            .flatMap { it.teacher.split(", ") }.distinct().ifEmpty { listOf("顾景行") }
        LmsCourseSummary(
            id = 9100 + index, name = course.name, courseCode = course.code, credit = course.credit,
            compulsory = true, startDate = demoTermStart.toString(), endDate = "2027-01-17",
            academicYear = LmsAcademicYear(code = "2026-2027", name = "2026-2027"),
            semester = LmsSemester(code = "2026-1", name = "第一学期"),
            instructors = teachers.map { LmsInstructor(name = it) },
            courseAttributes = LmsCourseAttributes(published = true),
        )
    }
    private val activities = courses.flatMapIndexed { index, course ->
        val topic = fixtures[index].topic
        val id = course.id * 10
        val deadline = start + if (index % 3 == 2) (-2).days else 7.days
        listOf(
            LmsActivity(id, course.id, LmsActivityType.MATERIAL, "$topic · 课件", published = true,
                description = "<p>复习$topic 的课堂笔记，并阅读示例讲义。</p>",
                uploads = listOf(LmsUpload(id = id, name = "$topic.png", type = "image/png", size = image.size.toLong(),
                    activityId = id, courseId = course.id))),
            LmsActivity(id + 1, course.id, LmsActivityType.HOMEWORK, "$topic · 作业", published = true,
                description = "<p>用自己的话概括$topic 的两个要点，并各举一个例子。</p>",
                startTime = (start - 7.days).toString(), endTime = deadline.toString(), deadline = deadline.toString(),
                isClosed = deadline <= start, submitTimes = 1),
        )
    }.associateBy { it.id }
    private val submitted = MutableStateFlow(courses.filterIndexed { index, _ -> index % 3 == 1 }.map { it.id * 10 + 1 }.toSet())

    override suspend fun myCourses() = courses
    override suspend fun courseActivities(courseId: Int) = activities.values.filter { it.courseId == courseId }.map(::withStatus)
    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = withStatus(activities.getValue(activityId))
    override suspend fun courseBulletins(courseId: Int): List<LmsBulletin> {
        val course = courses.firstOrNull { it.id == courseId } ?: return emptyList()
        return listOf(LmsBulletin(course.id * 10 + 2, course.id, "课程学习安排", "<p>本周请阅读课件并完成练习。</p>",
            start.toString(), createdBy = LmsBulletinAuthor(name = course.instructorNames)))
    }
    override suspend fun userSubmitCount(activityId: Int) = if (activityId in submitted.value) 1 else 0
    override val supportsLocalSubmission = true
    override suspend fun submitLocally(activityId: Int): LmsActivity {
        val activity = withStatus(activities.getValue(activityId))
        check(activity.type == LmsActivityType.HOMEWORK && !activity.isClosed) { "作业已截止或不可提交" }
        submitted.update { it + activityId }
        return withStatus(activity)
    }
    private fun withStatus(activity: LmsActivity) = activity.copy(
        userSubmitCount = if (activity.id in submitted.value) 1 else 0,
        isClosed = activity.isClosed || activity.deadline?.let { kotlin.time.Instant.parse(it) <= clock.now() } == true,
    )
    override suspend fun htmlToPlainText(html: String) = html.replace(Regex("<[^>]+>"), "")
    override suspend fun uploadBytes(upload: LmsUpload) = image.copyOf().takeIf { activities[upload.activityId]?.uploads?.contains(upload) == true }
    override suspend fun saveDownload(job: LmsDownloadJob) = LmsDownloadResult.Failed
    override val supportsDownload = false
    override val supportsImagePreview = true
    override val supportsSubmissionList = false
    override val supportsVideoQueue = false
    override suspend fun queueReplayVideos(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>) = 0
    override fun publicPathLabel() = ""

    private companion object {
        val image = kotlin.io.encoding.Base64.decode("iVBORw0KGgoAAAANSUhEUgAAAUAAAAC0CAIAAABqhmJGAAACx0lEQVR4nO3dsU0EURAFwYuD3AiLBHFxcZFIYCw0o6WlKr0Azpj2/upeb+8fZhbd6/FfYGZ/noDNwhOwWXgCNgtPwGbhCdgsPAGbhSdgs/AEbBaegM3CE7BZeAI2C0/AZuEJ2Cw8AZuFJ2Cz8ARsFp6AzcITsFl4AjYLT8Bm4QnYLDwBm4UnYLPwBGwWnoDNwhOwWXgCNgtPwGbhvX6ALAFDmIAhTMAQJmAIEzCECRjCBAxhAoYwAUOYgCHs7wF/fn3bf9jiNZAj4PwWr4EcAee3eA3kCDi/xWsgR8D5LV4DOQLOb/EayBFwfovXQI6A81u8BnIEnN/iNZAj4PwWr4EcAee3eA3keAsNYQKGMAFDmIAhTMAQJmAIEzCECRjCBAxhAoYwAUOYgCFMwBAmYAgTMIQJGMIEDGEChjABQ5iAIUzAECZgCBMwhAkYwgQMYf6ZweyxCdgsPAGbhSdgs/AEbBaegM3CE7BZeAI2C+/JgIHHCRjCBAxhAoYwAUOYgCFMwBAmYAgTMIQJGMIEDGEChjAfM5jNW8zsjoDN5i1mdkfAZvMWM7sjYLN5i5ndEbDZvMXM7gjYbN5iZncEbDZvMbM7Ajabt5jZHQ85IEzAECZgCBMwhAkYwgQMYQKGMAFDmIAhTMAQJmAIEzCE+ZjB7HCLrY4EbHa4xVZHAjY73GKrIwGbHW6x1ZGAzQ632OpIwGaHW2x1JGCzwy22OhKw2eEWWx15yAFhAoYwAUOYgCFMwBAmYAgTMIQJGMIEDGEChjABQ5iAIUzAECZgCBMwhAkYwgQMYQKGMAFDmIAhTMAQJmAIEzCECRjCBAxhAoYwAUOYgCFMwBAmYAgTMIQJGMIEDGEChjABQ5iAIUzAECZgCBMwhAkYwgQMYQKGMAFDmIAhTMAQJmAIEzCECRjCBAxhAoYwAUOYgCFMwBAmYAgTMIT9Aikg4R+OS5t/AAAAAElFTkSuQmCC")
    }
}
