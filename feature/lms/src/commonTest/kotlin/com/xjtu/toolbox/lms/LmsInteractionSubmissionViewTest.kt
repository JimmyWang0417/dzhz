package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LmsInteractionSubmissionViewTest {
    private val material = LmsActivity(11, 7, LmsActivityType.fromString("interaction"))
    private val classroom = LmsActivity(12, 7, LmsActivityType.fromString("classroom"))

    @Test fun interactiveMaterialAndClassroomHaveDifferentSchoolPages() {
        assertEquals("互动教材", material.type.displayName())
        assertEquals("随堂测试", classroom.type.displayName())
        assertEquals("https://lms-h5.xjtu.edu.cn/course/7/interactive-material/11/info", lmsInteractionUrl(material))
        assertEquals("https://lms-h5.xjtu.edu.cn/course/7/quiz/12/info", lmsInteractionUrl(classroom))
        assertNull(lmsInteractionUrl(material.copy(type = LmsActivityType.HOMEWORK)))
        assertNull(lmsInteractionUrl(material.copy(courseId = 0)))
        assertNull(lmsInteractionUrl(classroom.copy(id = -3)))
    }

    @Test fun embeddedLessonsStayOnCampusAndOnlyAcceptKnownActivities() {
        for (host in listOf("lms-h5", "login", "webvpn")) {
            assertEquals(true, LmsClassroomTask.allowsPage("https://$host.xjtu.edu.cn/path"))
        }
        for (url in listOf(null, "intent://test", "http://lms.xjtu.edu.cn", "https://xjtu.edu.cn.example.org",
            "https://outside.example@lms.xjtu.edu.cn", "https://outside.example\\.xjtu.edu.cn", "https://lms.xjtu.edu.cn:444")) {
            assertEquals(false, LmsClassroomTask.allowsPage(url))
        }
        assertNull(classroomTask(1, LmsClassroomAction("vote", -1)))
        assertNull(classroomTask(1, LmsClassroomAction("unknown", 4)))
        assertEquals("https://lms-h5.xjtu.edu.cn/course/1/quiz/4/info", classroomTask(1, LmsClassroomAction("classroom_exam", 4))?.url)
    }

    @Test fun schoolFallbackGroupsInteractiveMaterialsWithCourseware() {
        assertEquals(
            listOf(LmsCategory(LmsCategoryKeys.COURSEWARE, listOf(11)), LmsCategory(LmsCategoryKeys.OTHER, listOf(12))),
            lmsCategoriesByType(listOf(classroom, material)),
        )
    }
}
