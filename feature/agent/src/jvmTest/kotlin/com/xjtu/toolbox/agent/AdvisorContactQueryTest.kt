package com.xjtu.toolbox.agent

import com.xjtu.toolbox.hello.HelloProfile
import kotlin.test.Test
import kotlin.test.assertEquals

class AdvisorContactQueryTest {
    private val personal = HelloProfile(
        name = "学生姓名", sno = "学号", cardId = "校园卡号", birthdate = "生日", pictureUrl = "个人图片",
        departmentName = "学生院系", className = "学生班级",
    )

    @Test
    fun onlyNamedMentorsAreIncluded() {
        val profile = personal.copy(
            counselorName = "老师甲", counselorPhone = "000-1", counselorOffice = "办公室甲",
            classTeacherName = "老师乙", classTeacherPhone = "000-2",
        )
        val expected = listOf("辅导员：老师甲｜000-1｜办公室：办公室甲", "班主任：老师乙｜000-2")
        assertEquals(expected, advisorContactsFor(profile))
        assertEquals(expected.joinToString("\n"), advisorContactText(profile))
    }

    @Test
    fun missingProfileOrMissingNamesCannotExposeContactFields() {
        val missing = ToolReply.empty("advisor_contact")
        assertEquals(missing, advisorContactText(null))
        assertEquals(missing, advisorContactText(personal.copy(
            counselorName = " ", counselorPhone = "号码甲", counselorOffice = "办公室甲", classTeacherPhone = "号码乙",
        )))
        assertEquals("班主任：老师乙", advisorContactText(personal.copy(classTeacherName = "老师乙")))
    }
}
