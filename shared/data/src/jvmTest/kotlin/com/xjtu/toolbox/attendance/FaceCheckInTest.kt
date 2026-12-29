package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking

class FaceCheckInTest {
    @Test
    fun readsOnlyTodayAndGenericCapability() = runBlocking {
        val paths = mutableListOf<String>()
        val info = readFaceCheckIn { endpoint ->
            assertFalse(endpoint.paged)
            paths += endpoint.path
            when (endpoint) {
                AttendanceRead.HOME -> """{"code":0,"data":{"todayCourses":[
                    {"courseName":"甲","classroomName":"A","startTime":"08:00","endTime":"09:50",
                     "normalAttendanceStart":"07:45","normalAttendanceEnd":"08:00",
                     "lateAttendanceStart":"08:01","lateAttendanceEnd":"08:15","faceCheckInEnabled":true},
                    {"courseName":"乙","faceCheckInEnabled":false},
                    {"courseName":"丙","faceCheckInEnabled":true,"attendanceStatus":"NORMAL"},
                    {"courseName":"丁","faceCheckInEnabled":true,"attendanceStatus":"NOT_REQUIRED"},
                    {"courseName":"戊","faceCheckInEnabled":true,"teachingState":"ENDED"},
                    {"courseName":"己","faceCheckInEnabled":"false"}
                ]}}"""
                AttendanceRead.FACE_CAPABILITY -> """{"data":{"faceCompareAvailable":false,"available":true}}"""
                else -> throw AssertionError(endpoint)
            }.safeParseJsonObject()
        }
        assertEquals(listOf("/student/face-check-in/capability", "/student/home"), paths.sorted())
        assertEquals(false, info.serviceAvailable)
        val courses = requireNotNull(info.courses)
        assertEquals(FaceCheckInCourse("甲", "A", "08:00–09:50", "07:45–08:00", "08:01–08:15", FaceCheckInStatus.ENABLED), courses.first())
        assertEquals(
            listOf(
                FaceCheckInStatus.ENABLED, FaceCheckInStatus.DISABLED, FaceCheckInStatus.RECORDED,
                FaceCheckInStatus.NOT_REQUIRED, FaceCheckInStatus.ENDED, FaceCheckInStatus.UNKNOWN,
            ),
            courses.map { it.status },
        )
    }

    @Test
    fun emptyUnknownAndPartialAreDistinct() = runBlocking {
        val empty = readFaceCheckIn {
            if (it == AttendanceRead.HOME) """{"data":{"todayCourses":[]}}""".safeParseJsonObject()
            else error("service offline")
        }
        assertEquals(emptyList(), empty.courses)
        assertNull(empty.serviceAvailable)
        val partial = readFaceCheckIn {
            if (it == AttendanceRead.HOME) error("home offline")
            else """{"data":{"available":true}}""".safeParseJsonObject()
        }
        assertEquals(FaceCheckInInfo(courses = null, serviceAvailable = true), partial)
        assertEquals(FaceCheckInInfo(), readFaceCheckIn { """{"data":{}}""".safeParseJsonObject() })
        val ambiguous = readFaceCheckIn {
            """{"data":{"available":true,"faceCompareAvailable":"false"}}""".safeParseJsonObject()
        }
        assertNull(ambiguous.serviceAvailable)
    }

    @Test
    fun accountSwitchDiscardsBothResults() {
        assertFailsWith<AccountSwitchedException> {
            runBlocking {
                readFaceCheckIn {
                    if (it == AttendanceRead.HOME) throw AccountSwitchedException("考勤")
                    """{"data":{"available":true}}""".safeParseJsonObject()
                }
            }
        }
    }

    @Test
    fun cancellationIsNotAnUnknownResponse() {
        assertFailsWith<CancellationException> {
            runBlocking { readFaceCheckIn { throw CancellationException() } }
        }
    }
}
