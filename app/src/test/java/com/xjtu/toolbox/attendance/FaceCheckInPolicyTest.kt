package com.xjtu.toolbox.attendance

import android.app.Application
import android.net.Uri
import android.webkit.PermissionRequest
import kotlinx.coroutines.test.runTest
import okhttp3.Cookie
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FaceCheckInPolicyTest {
    private val origin = "https://bk-kq.xjtu.edu.cn"
    private val video = PermissionRequest.RESOURCE_VIDEO_CAPTURE
    private val audio = PermissionRequest.RESOURCE_AUDIO_CAPTURE

    @Test fun missingOrFailedCookieAcknowledgementDoesNotOpenThePage() = runTest {
        assertTrue(awaitFaceCookie { it(true) })
        assertFalse(awaitFaceCookie { it(false) })
        lateinit var late: (Boolean) -> Unit
        assertFalse(awaitFaceCookie { late = it })
        late(true)
    }

    @Test fun fallbackOnlySharesTicketsWithAnIsolatedProfile() {
        fun unexpected(): Boolean = error("unexpected fallback")
        assertEquals(FaceStorage.CONFIRMED, faceStorage(true, ::unexpected, ::unexpected))
        assertEquals(FaceStorage.ISOLATED, faceStorage(false, { true }, ::unexpected))
        assertEquals(FaceStorage.SINGLE_ACCOUNT, faceStorage(false, { false }, { true }))
        assertEquals(FaceStorage.BLOCKED, faceStorage(false, { false }, { false }))
        assertTrue(FaceStorage.CONFIRMED.shareLogin)
        assertTrue(FaceStorage.ISOLATED.shareLogin)
        assertFalse(FaceStorage.SINGLE_ACCOUNT.shareLogin)
        assertFalse(FaceStorage.BLOCKED.shareLogin)
    }

    @Test fun profileIsStableForRetriesButNotAcrossUsersOrSessions() {
        val names = FaceProfileNames()
        val cleanups = mutableListOf<String>()
        fun name(owner: String, epoch: Long) = names.forLogin(owner, epoch) { cleanups.add(it) }
        val first = name("alice", 1)
        assertFalse(first.contains("alice"))
        assertEquals(first, name("alice", 1))
        val switched = name("bob", 1)
        assertTrue(first != switched)
        assertTrue(switched != name("bob", 2))
        assertTrue(first != name("alice", 3))
        assertEquals(listOf("dzhz-face-"), cleanups)
        assertTrue(first != FaceProfileNames().forLogin("alice", 1) {})
    }

    @Test fun cameraOnlyForTheStudentMobilePageAndExactOrigin() {
        assertTrue(faceNavigationAllowed(FACE_CHECK_IN_URL))
        assertTrue(faceCameraAllowed(origin, FACE_CHECK_IN_URL))
        assertTrue(faceCameraAllowed("$origin:443/", "$FACE_CHECK_IN_URL?x=1#top"))
        for (url in listOf(
            "$origin/sa/auth/cas/login/student-h5", "$origin/student-h5?ticket=test", "$origin/studenth5/",
            "https://login.xjtu.edu.cn/cas/login", "https://cas.xjtu.edu.cn/",
        )) {
            assertTrue(url, faceNavigationAllowed(url))
            assertFalse(faceCameraAllowed(origin, url))
        }
        for (other in listOf(
            "http://bk-kq.xjtu.edu.cn", "https://bk-kq.xjtu.edu.cn.example.org",
            "https://bk-kq.xjtu.edu.cn:8443", "https://x@bk-kq.xjtu.edu.cn", "https://kq.xjtu.edu.cn",
            "https://webvpn.xjtu.edu.cn", "file:///bk-kq.xjtu.edu.cn", "about:blank",
        )) {
            val page = "$other/studenth5/student/home"
            assertFalse(other, faceNavigationAllowed(page))
            assertFalse(other, faceCameraAllowed(other, FACE_CHECK_IN_URL))
            assertFalse(other, faceCameraAllowed(origin, page))
        }
        assertFalse(faceCameraAllowed(origin, null))
        assertFalse(faceCameraAllowed(origin, "$origin/studenth5/student/../other"))
        assertFalse(faceCameraAllowed(origin, "$origin/studenth5/student/%2e%2e/other"))
        assertFalse(faceCameraAllowed("https://login.xjtu.edu.cn", FACE_CHECK_IN_URL))
    }

    @Test fun loginOnlyCopiesUnexpiredCasTicketsToTheirOwnHost() {
        fun cookie(host: String, name: String = "TGC", expires: Long = Long.MAX_VALUE) =
            Cookie.Builder().name(name).value("test").hostOnlyDomain(host).secure().httpOnly().expiresAt(expires).build()
        val login = cookie("login.xjtu.edu.cn")
        assertEquals(
            listOf(login),
            faceLoginCookies(listOf(
                login, cookie("cas.xjtu.edu.cn", expires = 1), cookie("xjtu.edu.cn"),
                cookie("login.xjtu.edu.cn", "SESSION"), cookie("bk-kq.xjtu.edu.cn", "business_token"),
            )),
        )
    }

    @Test fun requiresPageConsentAndAndroidPermissionForEachVideoOnlyRequest() {
        val camera = FaceCameraRequests { FACE_CHECK_IN_URL }
        for (request in listOf(Request(audio), Request(video, audio), Request("other"))) {
            camera.request(request)
            assertTrue(request.denied)
            assertFalse(camera.confirming)
        }
        val first = Request(video)
        camera.request(first)
        assertTrue(camera.confirming)
        camera.permissionResult(true)
        assertNull(first.granted)
        camera.confirm { camera.permissionResult(false) }
        assertTrue(first.denied)
        val second = Request(video)
        camera.request(second)
        assertTrue(camera.confirming)
        camera.confirm { camera.permissionResult(true) }
        assertEquals(listOf(video), second.granted)
        assertTrue(camera.used)
    }

    @Test fun cancelNavigationAccountChangeAndLateResultsCannotGrant() {
        var page: String? = FACE_CHECK_IN_URL
        val camera = FaceCameraRequests { page }
        val first = Request(video)
        camera.request(first)
        camera.confirm {}
        camera.cancel()
        assertTrue(first.denied)
        val overlapping = Request(video)
        camera.request(overlapping)
        assertTrue(overlapping.denied)
        camera.permissionResult(true)
        assertNull(overlapping.granted)
        val second = Request(video)
        camera.request(second)
        camera.confirm {}
        page = null
        camera.permissionResult(true)
        assertTrue(second.denied)
        page = FACE_CHECK_IN_URL
        val third = Request(video)
        camera.request(third)
        camera.withdrawn(third)
        assertFalse(camera.confirming)
        assertFalse(third.denied)
        assertNull(third.granted)
        assertFalse(camera.used)
    }

    private class Request(vararg resources: String) : PermissionRequest() {
        private val requested = resources.toList()
        var granted: List<String>? = null
        var denied = false
        override fun getResources(): Array<String> = requested.toTypedArray()
        override fun getOrigin(): Uri = Uri.parse("https://bk-kq.xjtu.edu.cn/")
        override fun grant(resources: Array<out String>) { granted = resources.toList() }
        override fun deny() { denied = true }
    }
}
