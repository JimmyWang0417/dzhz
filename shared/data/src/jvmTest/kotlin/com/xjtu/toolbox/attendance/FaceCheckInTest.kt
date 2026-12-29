package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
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
    fun onlySelectableCoursesQueryTheirOwnCapability() = runBlocking {
        val paths = mutableListOf<String>()
        val info = readFaceCheckIn { endpoint ->
            paths += endpoint.path
            assertFalse(endpoint.paged)
            when (endpoint) {
                AttendanceRead.HOME -> """{"data":{"todayCourses":[
                    {"courseName":"甲","courseId":9007199254740993,"teacherName":" 张老师 ","courseCode":" CS01 ","faceCheckInEnabled":true},
                    {"courseName":"乙","courseId":"abc_A-1","faceCheckInEnabled":true}
                ]}}"""
                AttendanceRead.FACE_CAPABILITY -> """{"data":{"available":true}}"""
                AttendanceRead.COURSE_FACE_CAPABILITY -> """{"data":{"faceCompareAvailable":false,"available":true}}"""
                else -> throw AssertionError(endpoint.path)
            }.safeParseJsonObject()
        }
        assertEquals(listOf("/student/face-check-in/capability", "/student/home", "/student/home/face-check-in/capability"), paths.sorted())
        assertEquals(true, info.serviceAvailable)
        assertEquals(false, info.courseServiceAvailable)
        val courses = requireNotNull(info.courses)
        assertEquals(listOf("9007199254740993", "abc_A-1"), courses.map { it.courseId })
        assertEquals("张老师", courses.first().teacher)
        assertEquals("CS01", courses.first().courseCode)
    }

    @Test
    fun unselectableCoursesDoNotRequestCourseCapability() = runBlocking {
        val info = readFaceCheckIn { endpoint ->
            when (endpoint) {
                AttendanceRead.HOME -> """{"data":{"todayCourses":[
                    {"courseName":"甲","id":5,"faceCheckInEnabled":true},
                    {"courseName":"乙","courseId":"../bad","faceCheckInEnabled":true},
                    {"courseName":"丙","courseId":false,"faceCheckInEnabled":true},
                    {"courseName":"丁","courseId":1.5,"faceCheckInEnabled":true},
                    {"courseName":"戊","courseId":3,"faceCheckInEnabled":true,"teachingState":"ENDED"},
                    {"courseName":"己","courseId":4,"faceCheckInEnabled":true},
                    {"courseName":"庚","courseId":"4","faceCheckInEnabled":true}
                ]}}"""
                AttendanceRead.FACE_CAPABILITY -> """{"data":{"available":true}}"""
                else -> throw AssertionError(endpoint.path)
            }.safeParseJsonObject()
        }
        assertNull(info.courseServiceAvailable)
        assertEquals(listOf(null, null, null, null, "3", "4", "4"), info.courses?.map { it.courseId })
    }

    @Test
    fun genericLocationDoesNotRequireAnIdentifiedClassroom() = runBlocking {
        val found = readFaceCheckInLocation(null) {
            assertEquals("/student/face-check-in/location", it.path)
            assertFalse(it.paged)
            """{"data":{"located":false,"message":" 未识别 ","allowed":false}}""".safeParseJsonObject()
        }
        assertEquals(FaceCheckInLocation("", "未识别", blocked = false), found)
        assertNull(readFaceCheckInLocation(null) { """{"data":{}}""".safeParseJsonObject() })
        assertNull(readFaceCheckInLocation(null) { error("offline") })
    }

    @Test
    fun courseLocationHonoursTheSchoolNetworkCheck() = runBlocking {
        suspend fun location(body: String) = requireNotNull(readFaceCheckInLocation("C_12-A") { endpoint ->
            assertEquals("/student/home/courses/C_12-A/ap-location", endpoint.path)
            assertTrue(AttendanceRead.isCourseLocation(endpoint.path))
            assertFalse(endpoint.paged)
            body.safeParseJsonObject()
        })
        assertEquals(FaceCheckInLocation("A102", "", blocked = false), location(
            """{"data":{"classroomName":"A102","checkRequired":true,"located":true,"matched":true}}""",
        ))
        assertTrue(location("""{"checkRequired":true,"located":true,"matched":true,"allowed":false}""").blocked)
        assertTrue(location("""{"checkRequired":true,"located":false,"matched":true}""").blocked)
        assertTrue(location("""{"checkRequired":true,"located":true,"matched":false}""").blocked)
        assertTrue(location("""{"checkRequired":true,"located":true}""").blocked)
        assertTrue(location("""{"checkRequired":true,"located":"true","matched":true}""").blocked)
        assertFalse(location("""{"checkRequired":false,"matched":false,"allowed":false}""").blocked)
    }

    @Test
    fun invalidIdentifiersNeverOpenTheGenericOrAnotherRoute() = runBlocking {
        for (id in listOf("", "0", "00", "-1", "1.5", "true", "null", "../a", "a/b", "A%2Fb", "a?b", "a#b",
            " 1", "1 ", "1\n", "https://example.com", "a".repeat(65))) {
            assertNull(readFaceCheckInLocation(id) { throw AssertionError(it.path) })
            assertFalse(AttendanceRead.isCourseLocation("/student/home/courses/$id/ap-location"))
        }
        assertFalse(AttendanceRead.isCourseLocation("/student/home/courses/12/ap-location/extra"))
        assertFalse(AttendanceRead.isCourseLocation("/student/home/courses/12"))
        assertTrue(AttendanceRead.isCourseLocation("/student/home/courses/12/ap-location"))
    }

    @Test
    fun locationDoesNotSwallowCancellationOrAccountChanges() {
        assertFailsWith<CancellationException> {
            runBlocking { readFaceCheckInLocation("7") { throw CancellationException() } }
        }
        assertFailsWith<AccountSwitchedException> {
            runBlocking { readFaceCheckInLocation(null) { throw AccountSwitchedException("考勤") } }
        }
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
