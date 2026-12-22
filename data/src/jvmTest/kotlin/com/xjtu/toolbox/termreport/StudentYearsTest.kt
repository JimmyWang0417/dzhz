package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.profile.*
import com.xjtu.toolbox.util.TermYears
import kotlin.test.*

class StudentYearsTest {
    private fun doc(grade: String = "2024级", length: String = "4年", restricted: Boolean = false,
                    level: StudentFieldLevel = StudentFieldLevel.PUBLIC): StudentInfoDoc {
        val fields = listOf(StudentInfoField("入学年级", "", grade, level), StudentInfoField("学制", "", length, level))
        return StudentInfoDoc(listOf(StudentInfoPart("基本信息", listOf(fields), restricted)))
    }

    @Test fun profileWinsWithoutOpeningPublicCache() {
        assertEquals(StudentYears(2023, 5), cachedStudentYears(HelloProfile(grade = 2023, schoolingLen = 5)) { error("unused") })
    }

    @Test fun fallbackRequiresBothPublicFieldsFromOneRecord() {
        assertEquals(StudentYears(2024, 4), cachedStudentYears(HelloProfile(grade = 2021)) { doc() })
        for (record in listOf(doc("1989级"), doc(length = ""), doc(length = "11年"),
            doc(restricted = true), doc(level = StudentFieldLevel.PERSONAL), doc(level = StudentFieldLevel.SENSITIVE))) {
            assertNull(cachedStudentYears(null) { record })
        }
    }

    @Test fun staleOwnersCannotReadOrPublish() {
        var current = true
        assertNull(cachedStudentYears(null, { current }) { current = false; doc() })
        assertNull(cachedStudentYears(null, { current }) { error("stale") })
    }

    @Test fun scheduleTermPickerUsesOnlyTheCurrentOwnersCachedGrade() {
        val terms = listOf("2024-2025-1", "2024春", "2023-2024-1", "未知")
        val years = cachedStudentYears(null) { doc() }
        assertEquals(listOf("2024-2025-1", "未知"), TermYears.sinceEnroll(terms, years?.grade) { it })
        val stale = cachedStudentYears(null, { false }) { error("stale") }
        assertEquals(terms, TermYears.sinceEnroll(terms, stale?.grade) { it })
    }
}
