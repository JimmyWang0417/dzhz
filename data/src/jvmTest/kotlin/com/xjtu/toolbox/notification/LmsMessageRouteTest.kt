package com.xjtu.toolbox.notification

import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals

class LmsMessageRouteTest {
    private val homework = LmsNotification(type = "homework_expiring", courseId = 7, activityId = 42)
    private val bulletin = LmsNotification(type = "bulletin_created", bulletinId = 42)

    @Test fun singleMessageOpensTheSpecificActivityOrCourse() {
        assertEquals(AppRoute.Lms(7, 42), ReminderRules.lmsMessageRoute(listOf(homework)))
        val exam = homework.copy(type = "exam_expiring", activityId = -42)
        assertEquals(AppRoute.Lms(7, -42), ReminderRules.lmsMessageRoute(listOf(exam)))
        assertEquals(AppRoute.Lms(7), ReminderRules.lmsMessageRoute(listOf(homework.copy(activityId = null))))
    }

    @Test fun courseAndOrgAnnouncementsKeepTheirScope() {
        val course = bulletin.copy(courseId = 7, courseName = "数学")
        assertEquals(AppRoute.Lms(bulletinId = 42), ReminderRules.lmsMessageRoute(listOf(bulletin)))
        assertEquals(AppRoute.Lms(7, bulletinId = 42), ReminderRules.lmsMessageRoute(listOf(course)))
        assertEquals(AppRoute.Lms(7), ReminderRules.lmsMessageRoute(listOf(course.copy(bulletinId = null))))
    }

    @Test fun multipleOrIncompleteMessagesOpenTheMessageList() {
        val inbox = AppRoute.Lms(messages = true)
        assertEquals(inbox, ReminderRules.lmsMessageRoute(listOf(homework, homework.copy(activityId = 5))))
        assertEquals(inbox, ReminderRules.lmsMessageRoute(listOf(homework.copy(courseId = 0))))
        assertEquals(inbox, ReminderRules.lmsMessageRoute(listOf(bulletin.copy(courseName = "数学"))))
    }
}
