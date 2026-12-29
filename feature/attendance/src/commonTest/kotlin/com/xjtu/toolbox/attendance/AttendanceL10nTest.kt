package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nTbdMarkers
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.TbdRange
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AttendanceL10nTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun switchesBetweenZhAndEnWithPlaceholdersAndStatus() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = AttendanceStrings.current
        assertEquals("考勤", zh.title)
        assertEquals("2026-03-05 · 第1-2节 · 正常", zh.recordDetail("2026-03-05", 1, 2, WaterType.NORMAL.localizedName(zh)))
        assertEquals("未知", WaterType.UNKNOWN.localizedName(zh))

        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = AttendanceStrings.current
        assertEquals("Attendance", en.title)
        assertEquals("2026-03-05 · Period 1-2 · Normal", en.recordDetail("2026-03-05", 1, 2, WaterType.NORMAL.localizedName(en)))
        assertEquals("Unknown", WaterType.UNKNOWN.localizedName(en))
    }

    @Test
    fun faceCheckInShowsOnlyReportedWindows() {
        val course = FaceCheckInCourse("A", "", "", "07:45–08:00", "08:01–08:15", FaceCheckInStatus.ENABLED)
        val zh = AttendanceStrings.of(ResolvedLanguage.ZH_CN)
        val en = AttendanceStrings.of(ResolvedLanguage.EN)
        assertEquals("本节课支持人脸签到\n正常签到 07:45–08:00\n迟到签到 08:01–08:15", course.note(zh))
        assertEquals("This class supports face check-in\nOn time 07:45–08:00", course.copy(lateWindow = "").note(en))
        assertEquals(
            "本节课未开放人脸签到\n正常签到 07:45–08:00\n迟到签到 08:01–08:15",
            course.copy(status = FaceCheckInStatus.DISABLED).note(zh),
        )
        assertEquals(
            "请在学校页面查看签到状态\n正常签到 07:45–08:00\n迟到签到 08:01–08:15",
            course.copy(status = FaceCheckInStatus.UNKNOWN).note(zh),
        )
    }

    @Test
    fun faceCheckInOpensOnlyTheOfficialUndergraduatePage() {
        val urls = mutableListOf<String>()
        for (type in listOf(null, AccountType.POSTGRADUATE, AccountType.UNDERGRADUATE)) {
            faceCheckInLauncher(type) { urls += it }?.invoke()
        }
        assertEquals(listOf("https://bk-kq.xjtu.edu.cn/studenth5/student/home"), urls)
    }

    @Test
    fun friendlyErrorUiTextFollowsActiveLanguage() {
        val err = FriendlyError.uiText(RuntimeException("boom")) { AttendanceStrings.of(it).actionLoadAttendance }
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertTrue("加载考勤失败" in err.resolve())
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertTrue("Failed to load attendance" in err.resolve())
    }

    @Test
    fun tbdEntriesAreCountedPerLanguageAndEmitInvisibleRanges() {
        assertEquals(0, AttendanceStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertEquals(4, AttendanceStrings.tbdCount(ResolvedLanguage.EN))
        assertTrue(AttendanceStrings.hasTbd(ResolvedLanguage.EN))
        val raw = AttendanceStrings.of(ResolvedLanguage.EN).tabStreams
        assertTrue(L10nTbdMarkers.containsTbdMarkers(raw))
        val parsed = L10nTbdMarkers.parse(raw)
        assertEquals("Check-ins", parsed.plainText)
        assertEquals(listOf(TbdRange(0, "Check-ins".length)), parsed.ranges)
    }
}
