package com.xjtu.toolbox.settings

import com.xjtu.toolbox.notification.ReminderKind
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileBackgroundCheckPreferencesTest {
    @Test
    fun onlySchoolChecksAppearInAndroidOrderAndOnlyGradesDefaultOn() {
        assertEquals(
            listOf(ReminderKind.LIBRARY, ReminderKind.SCHEDULE, ReminderKind.SWIPE, ReminderKind.LMS,
                ReminderKind.LMS_MESSAGE, ReminderKind.GRADE, ReminderKind.CAMPUS_CARD),
            mobileBackgroundCheckKinds,
        )
        assertEquals(listOf(ReminderKind.GRADE), mobileBackgroundCheckKinds.filter { it.defaultEnabled })
    }

    @Test
    fun channelInstructionsAreOnlyShownForHostsWithSeparateLmsChannels() {
        val row = mobileBackgroundChecks.single { it.kind == ReminderKind.LMS_MESSAGE }
        assertEquals("作业退回、成绩、讨论回复、公告等", row.summaryFor(false))
        assertEquals("作业退回、成绩、讨论回复、公告等；各类可在系统通知设置的「学堂消息」里单独关", row.summaryFor(true))
        mobileBackgroundChecks.filterNot { it === row }.forEach {
            assertEquals(it.summaryFor(false), it.summaryFor(true))
        }
    }
}
