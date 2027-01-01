package com.xjtu.toolbox.settings

import com.xjtu.toolbox.notification.ReminderKind
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.assertNotEquals
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertEquals

class MobileBackgroundCheckPreferencesTest {
    @Test
    fun mountedPreferencesFollowTheCurrentLanguage() {
        val row = mobileBackgroundChecks.single { it.kind == ReminderKind.LMS_MESSAGE }
        val timing = ScheduleTiming.EXACT
        try {
            AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
            val zh = listOf(row.summaryFor(false), row.summaryFor(true), timing.summary)
            AppLocale.overrideForTest(ResolvedLanguage.EN)
            assertNotEquals(zh[0], row.summaryFor(false))
            assertNotEquals(zh[1], row.summaryFor(true))
            assertNotEquals(zh[2], timing.summary)
            assertFalse(".." in row.summaryFor(true))
        } finally {
            AppLocale.overrideForTest(null)
        }
    }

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
