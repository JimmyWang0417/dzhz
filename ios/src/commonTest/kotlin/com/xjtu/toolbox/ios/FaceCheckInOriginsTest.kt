package com.xjtu.toolbox.ios

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FaceCheckInOriginsTest {
    @Test
    fun onlyTheStudentPageMayRequestTheCamera() {
        val home = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"
        assertTrue(faceNavigationAllowed(home))
        assertTrue(faceStudentPage(home))
        val explicit = home.replace(".cn/", ".cn:443/")
        assertTrue(faceStudentPage(explicit))
        assertTrue(faceNavigationAllowed(explicit))
        assertFalse(faceStudentPage("https://user@bk-kq.xjtu.edu.cn:443/studenth5/student/home"))
        assertFalse(faceStudentPage("https://bk-kq.xjtu.edu.cn:443/student-h5"))
        assertTrue(faceNavigationAllowed("https://login.xjtu.edu.cn:443/cas/login"))
        for (url in listOf("https://bk-kq.xjtu.edu.cn/student-h5?ticket=test", "https://login.xjtu.edu.cn/cas/login?service=abc", "https://bk-kq.xjtu.edu.cn/sa/auth/cas/login")) {
            assertTrue(faceNavigationAllowed(url))
            assertFalse(faceStudentPage(url))
        }
        for (url in listOf(null, home.replace("https:", "http:"), home.replace(".cn/", ".cn@evil.example/"),
            home.replace(".cn/", ".cn.evil.example/"), home.replace(".cn/", ".cn:444/"), "$home/../a", "$home/%2e%2e/a")) {
            assertFalse(faceNavigationAllowed(url))
            assertFalse(faceStudentPage(url))
        }
    }
}
