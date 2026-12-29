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

    @Test fun schoolFallbackGroupsInteractiveMaterialsWithCourseware() {
        assertEquals(
            listOf(LmsCategory(LmsCategoryKeys.COURSEWARE, listOf(11)), LmsCategory(LmsCategoryKeys.OTHER, listOf(12))),
            lmsCategoriesByType(listOf(classroom, material)),
        )
    }
}
