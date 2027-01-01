package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.hello.HelloProfile
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AgentUserProfileTest {
    private val studentId = "2256123456"
    private val hello = HelloProfile(
        name = "张建国", sno = studentId, grade = 2024, departmentName = "物理学院", academyName = "彭康书院", professionName = "应用物理学",
        className = "物理41", counselorName = "李老师", counselorPhone = "02982660000", classTeacherName = "王老师",
    )

    private fun lines(callName: String = "", id: String = studentId, term: String? = "2026-2027-1", profile: HelloProfile? = hello) =
        agentUserProfile(callName, "兴庆校区", AccountType.UNDERGRADUATE, id, term, profile, college = null, thisYear = 2026).lines()

    @Test
    fun theRecordComesBeforeTheStudentNumber() {
        assertEquals(
            listOf(
                "- 称呼：「小张」", "- 身份：本科生", "- 年级：2024 级，当前 大三上（2026-2027-1 学期）", "- 生源地：陕西", "- 学院：物理学院",
                "- 书院：彭康书院", "- 专业：应用物理学", "- 班级：物理41", "- 常用校区：兴庆校区", "- 辅导员：李老师", "- 班主任：王老师",
            ),
            lines(callName = "小张"),
        )
    }

    @Test
    fun theStudentNumberIsOnlyUsedOnTheDevice() {
        val context = lines(profile = null)
        assertContains(context, "- 年级：2025 级，当前 大二上（2026-2027-1 学期）")
        for (secret in listOf(studentId, "61", "张建国", "02982660000")) {
            assertFalse((context + lines()).any { secret in it }, secret)
        }
    }

    @Test
    fun aPhoneNumberSaysNothingAboutTheStudent() {
        val context = lines(id = "13800138000", profile = null)
        assertEquals(listOf("- 身份：本科生", "- 年级：当前 2026-2027-1 学期", "- 常用校区：兴庆校区"), context)
    }
}
