package com.xjtu.toolbox.sports

import android.app.Application
import android.net.Uri
import android.view.MotionEvent
import android.widget.FrameLayout
import com.xjtu.toolbox.fitness.FitnessProtocol
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import okhttp3.Cookie

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SportsRunWebTest {
    @Test fun onlyTheRunningRouteKeepsScreenOnAndGuardsLeaving() {
        assertTrue(isSportsRunActive("$SPORTS_RUN_WEB_ORIGIN/bdlp_h5_fitness_test/#/pages/run/runing?id=1"))
        assertFalse(isSportsRunActive("$SPORTS_RUN_WEB_ORIGIN/bdlp_h5_fitness_test/#/pages/run/index?from=runing"))
        assertFalse(isSportsRunActive("$SPORTS_RUN_WEB_ORIGIN/bdlp_h5_fitness_test/"))
    }

    @Test fun onlyUnexpiredSportsHostCookiesCanEnterTheRunWebView() {
        fun cookie(host: String, expired: Boolean = false) = Cookie.Builder().name("synthetic")
            .value("test").domain(host).path("/bdlp_h5_fitness_test/")
            .apply { if (expired) expiresAt(1) }.build()
        val valid = cookie("tyxylp.xjtu.edu.cn")
        assertEquals(listOf(valid), sportsRunCookies(listOf(valid,
            cookie("xjtu.edu.cn"), cookie("login.xjtu.edu.cn"), cookie("webvpn.xjtu.edu.cn"),
            cookie("tyxylp.xjtu.edu.cn", expired = true))))
    }

    @Test fun releaseKeepsHostOnlyCookiesHostOnlyAndPreservesScope() {
        val hostOnly = Cookie.Builder().name("host").value("value")
            .hostOnlyDomain("tyxylp.xjtu.edu.cn").path("/bdlp_h5_fitness_test/").secure().build()
        val domain = Cookie.Builder().name("domain").value("value")
            .domain("tyxylp.xjtu.edu.cn").path("/").secure().build()
        assertEquals(
            "host=; Path=/bdlp_h5_fitness_test/; Max-Age=0; Secure",
            sportsRunExpiredCookie(hostOnly),
        )
        assertEquals(
            "domain=; Domain=tyxylp.xjtu.edu.cn; Path=/; Max-Age=0; Secure",
            sportsRunExpiredCookie(domain),
        )
    }
    private val tokens = mapOf(
        "uid" to "synthetic-user", "token" to "synthetic&token=+value", "school_id" to "synthetic-school",
        "term_id" to "synthetic-term", "student_num" to "synthetic-student", "card_id" to "synthetic-card",
        "user_type" to "2", "nonce" to "synthetic-nonce", "login_type" to "4",
    )

    @Test fun webEntryBootstrapsSchoolRunPageWithEncodedHashCredentialsOnly() {
        val entry = sportsRunWebEntry(tokens)
        val uri = Uri.parse(entry)
        assertTrue(isSportsRunWebOrigin(entry))
        assertNull(uri.query)
        assertTrue(uri.fragment.orEmpty().startsWith("/pages/run/index?"))
        val launch = FitnessProtocol.extractLaunch(entry)
        assertEquals(tokens["token"], launch.session["token"])
        assertEquals(tokens["term_id"], launch.session["term_id"])
        assertEquals(1, launch.session["role"])
        assertFalse(entry.substringBefore('#').contains("synthetic"))
    }

    @Test fun incompleteSessionCannotLaunchAnotherCachedWebAccount() {
        assertThrows(IllegalStateException::class.java) { sportsRunWebEntry(tokens - "token") }
        assertThrows(IllegalStateException::class.java) { sportsRunWebEntry(tokens + ("uid" to "")) }
    }

    @Test fun locationMayOnlyBeGrantedToExactSchoolHttpsOrigin() {
        assertTrue(isSportsRunWebOrigin(SPORTS_RUN_WEB_ORIGIN))
        assertTrue(isSportsRunWebOrigin("$SPORTS_RUN_WEB_ORIGIN:443/"))
        listOf(
            "http://tyxylp.xjtu.edu.cn", "https://tyxylp.xjtu.edu.cn.evil.example",
            "https://tyxylp.xjtu.edu.cn:8443", "https://evil.example@tyxylp.xjtu.edu.cn",
            "file:///tyxylp.xjtu.edu.cn", "https://login.xjtu.edu.cn",
        ).forEach { assertFalse(it, isSportsRunWebOrigin(it)) }
    }

    @Test fun activeAndUnfinishedRunsBothRequireExitConfirmation() {
        val script = sportsRunBackConfirmationScript()
        assertTrue(script.contains("v.isStart"))
        assertTrue(script.contains("Number(v.runTime)>0"))
        assertTrue(script.contains("catch(e){return true;}"))
    }

    @Test fun mapTouchKeepsParentFromTakingOverUntilTheGestureEnds() {
        val context = RuntimeEnvironment.getApplication()
        var disallowed = false
        val parent = object : FrameLayout(context) {
            override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
                disallowed = disallowIntercept
                super.requestDisallowInterceptTouchEvent(disallowIntercept)
            }
        }
        val web = com.xjtu.toolbox.browser.GestureLockedWebView(context)
        parent.addView(web)
        fun touch(action: Int) {
            val event = MotionEvent.obtain(0, 0, action, 100f, 100f, 0)
            try { web.onTouchEvent(event) } finally { event.recycle() }
        }
        try {
            touch(MotionEvent.ACTION_DOWN)
            assertTrue(disallowed)
            touch(MotionEvent.ACTION_MOVE)
            assertTrue(disallowed)
            touch(MotionEvent.ACTION_CANCEL)
            assertFalse(disallowed)
            touch(MotionEvent.ACTION_DOWN)
            assertTrue(disallowed)
            touch(MotionEvent.ACTION_UP)
            assertFalse(disallowed)
        } finally {
            parent.removeView(web)
            web.destroy()
        }
    }
}
