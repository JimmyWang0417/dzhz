package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LmsCourseToolsUrlTest {
    @Test fun selectsCurrentCourseWithoutCredentialsOrGuessedRole() {
        assertEquals("https://lms-new.xjtu.edu.cn/course/12", courseToolsUrl(LMS_SITE_URL, 12))
        assertEquals("https://school.example/course/75", courseToolsUrl("https://school.example/", 75))
    }

    @Test fun invalidCourseCannotOpenAnotherCourse() {
        for (id in listOf(0, -1)) assertFailsWith<IllegalArgumentException> { courseToolsUrl(LMS_SITE_URL, id) }
    }
}
