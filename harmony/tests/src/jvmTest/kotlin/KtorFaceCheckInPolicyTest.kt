import com.xjtu.toolbox.mobile.KtorFaceCheckInPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KtorFaceCheckInPolicyTest {
    private val home = "https://bk-kq.xjtu.edu.cn/studenth5/student/home"
    private val explicitPort = "https://bk-kq.xjtu.edu.cn:443/studenth5/student/home"
    private val origin = "https://bk-kq.xjtu.edu.cn"

    @Test
    fun navigationAllowAndDenyMatrix() {
        assertEquals(
            listOf("https://bk-kq.xjtu.edu.cn", "https://login.xjtu.edu.cn", "https://cas.xjtu.edu.cn"),
            KtorFaceCheckInPolicy.navigationOrigins,
        )
        for (url in listOf(
            home,
            explicitPort,
            "$home?tab=face#top",
            "https://bk-kq.xjtu.edu.cn/student-h5?ticket=abc",
            "https://bk-kq.xjtu.edu.cn/studenth5",
            "https://bk-kq.xjtu.edu.cn/studenth5/login",
            "https://bk-kq.xjtu.edu.cn/sa/auth/cas/login",
            "https://login.xjtu.edu.cn/cas/login?service=x",
            "https://login.xjtu.edu.cn:443/cas/login",
            "https://cas.xjtu.edu.cn/cas/login",
        )) {
            assertTrue(KtorFaceCheckInPolicy.isNavigationAllowed(url), "expected allowed: $url")
        }
        for (url in listOf(
            null,
            "",
            "http://bk-kq.xjtu.edu.cn/studenth5/student/home",
            "https://bk-kq.xjtu.edu.cn:8443/studenth5/student/home",
            "https://user@bk-kq.xjtu.edu.cn/studenth5/student/home",
            "https://user@bk-kq.xjtu.edu.cn:443/studenth5/student/home",
            "https://bk-kq.xjtu.edu.cn.evil.example/studenth5/student/home",
            "https://sub.bk-kq.xjtu.edu.cn/studenth5/student/home",
            "https://kq.xjtu.edu.cn/studenth5/student/home",
            "https://webvpn.xjtu.edu.cn/studenth5/student/home",
            "https://bk-kq.xjtu.edu.cn/other/app",
            "https://bk-kq.xjtu.edu.cn/studenth5/student/home/../login",
            "https://bk-kq.xjtu.edu.cn/studenth5/student/home/%2e%2e/a",
            "https://bk-kq.xjtu.edu.cn/studenth5/student/home\\foo",
            "https://bk-kq.xjtu.edu.cn/studenth5/student/home\nfoo",
            "file:///bk-kq.xjtu.edu.cn/studenth5/student/home",
            "about:blank",
            "javascript:alert(1)",
        )) {
            assertFalse(KtorFaceCheckInPolicy.isNavigationAllowed(url), "expected denied: $url")
        }
    }

    @Test
    fun loginPagesNeverAllowCameraOrScriptInjection() {
        for (url in listOf(
            "https://login.xjtu.edu.cn/cas/login",
            "https://cas.xjtu.edu.cn/cas/login",
            "https://bk-kq.xjtu.edu.cn/sa/auth/cas/login",
            "https://bk-kq.xjtu.edu.cn/studenth5/login",
            "https://bk-kq.xjtu.edu.cn/studenth5/login?next=/studenth5/student/home",
        )) {
            assertTrue(KtorFaceCheckInPolicy.isLoginPage(url), "expected login: $url")
            assertFalse(KtorFaceCheckInPolicy.isStudentPage(url), "not student: $url")
            assertFalse(
                KtorFaceCheckInPolicy.canInjectFaceScript(url, foreground = true, current = true, committed = true, hasFailure = false),
                "script forbidden on login: $url",
            )
            assertFalse(
                KtorFaceCheckInPolicy.canRequestCamera(origin, url, foreground = true, current = true, committed = true, hasFailure = false),
                "camera forbidden on login: $url",
            )
        }
        assertFalse(KtorFaceCheckInPolicy.isStudentPage("https://bk-kq.xjtu.edu.cn/student-h5?ticket=t"))
        assertFalse(KtorFaceCheckInPolicy.canInjectFaceScript("https://bk-kq.xjtu.edu.cn/student-h5?ticket=t", true, true, true, false))
    }

    @Test
    fun cameraAndScriptRequireStrictOriginAndActiveState() {
        assertTrue(KtorFaceCheckInPolicy.canInjectFaceScript(home, true, true, true, false))
        assertTrue(KtorFaceCheckInPolicy.canInjectFaceScript(explicitPort, true, true, true, false))
        assertFalse(KtorFaceCheckInPolicy.canInjectFaceScript(home, false, true, true, false))
        assertFalse(KtorFaceCheckInPolicy.canInjectFaceScript(home, true, false, true, false))
        assertFalse(KtorFaceCheckInPolicy.canInjectFaceScript(home, true, true, false, false))
        assertFalse(KtorFaceCheckInPolicy.canInjectFaceScript(home, true, true, true, true))

        for (validOrigin in listOf(origin, "$origin/", "https://bk-kq.xjtu.edu.cn:443", "https://bk-kq.xjtu.edu.cn:443/")) {
            assertTrue(
                KtorFaceCheckInPolicy.canRequestCamera(validOrigin, home, true, true, true, false),
                "expected camera allowed for origin=$validOrigin",
            )
        }
        for (badOrigin in listOf(
            null,
            "",
            "http://bk-kq.xjtu.edu.cn",
            "https://bk-kq.xjtu.edu.cn:8443",
            "https://user@bk-kq.xjtu.edu.cn",
            "https://bk-kq.xjtu.edu.cn.evil.example",
            "https://sub.bk-kq.xjtu.edu.cn",
            "https://login.xjtu.edu.cn",
            "https://cas.xjtu.edu.cn",
            "https://kq.xjtu.edu.cn",
            "https://bk-kq.xjtu.edu.cn/studenth5/student/home",
            "https://bk-kq.xjtu.edu.cn/?a=1",
            "https://bk-kq.xjtu.edu.cn/#frag",
        )) {
            assertFalse(
                KtorFaceCheckInPolicy.canRequestCamera(badOrigin, home, true, true, true, false),
                "expected camera denied for origin=$badOrigin",
            )
        }
        assertFalse(KtorFaceCheckInPolicy.canRequestCamera(origin, home, false, true, true, false))
        assertFalse(KtorFaceCheckInPolicy.canRequestCamera(origin, home, true, false, true, false))
        assertFalse(KtorFaceCheckInPolicy.canRequestCamera(origin, home, true, true, false, false))
        assertFalse(KtorFaceCheckInPolicy.canRequestCamera(origin, home, true, true, true, true))
    }
}
