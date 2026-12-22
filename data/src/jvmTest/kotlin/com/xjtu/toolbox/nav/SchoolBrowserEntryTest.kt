package com.xjtu.toolbox.nav

import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.profile.isSchoolCertificateLink
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsApplyMode
import com.xjtu.toolbox.ss.openActivityWeb
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SchoolBrowserEntryTest {
    @Test fun missingSessionStillChecksAccountAndNetworkBeforeOpeningSchoolLinks() {
        val policy = MobileRoutePolicy({ false }, "demo")
        val urls = EnrollmentCertificate.entries.map { it.url } + EnrollmentCertificate.HOME
        for (url in urls) {
            val page = AppRoute.Browser(url)
            for (online in listOf(true, false)) {
                val notices = mutableListOf<String>()
                openCertificateTarget(page, { route ->
                    policy.open(route, false, false, { online }, { false }, {}, {}, null,
                        { notices += it }, navigate = { error("unavailable route opened") })
                }, null, { error("school link opened externally") })
                assertTrue(notices.single().contains(if (online) "登录" else "联网"))
            }
            val handed = mutableListOf<AppRoute>()
            openCertificateTarget(page, { error("skipped session") }, { handed += it }, { error("external") })
            assertEquals(listOf<AppRoute>(page), handed)
        }
    }

    @Test fun externalCertificatesAndNativeTranscriptsNeverRequestSchoolCookies() {
        val events = mutableListOf<String>()
        for (page in listOf(AppRoute.Browser("https://cjcx.neea.edu.cn/"), AppRoute.Transcript)) {
            openCertificateTarget(page, { events += "native" }, { error("unexpected handoff") }, { events += "web" })
        }
        assertEquals(listOf("web", "native"), events)
    }

    @Test fun onlyListedSchoolCertificatesMatch() {
        val root = "https://dzpz.xjtu.edu.cn/"
        assertTrue(isSchoolCertificateLink(AppRoute.Browser(root)))
        EnrollmentCertificate.entries.forEach {
            assertTrue(isSchoolCertificateLink(AppRoute.Browser(it.url)))
            assertFalse(isSchoolCertificateLink(AppRoute.Browser(it.url + "&extra=1")))
        }
        assertFalse(isSchoolCertificateLink(AppRoute.Browser(root, root)))
        assertFalse(isSchoolCertificateLink(AppRoute.Browser(root + "other")))
        assertFalse(isSchoolCertificateLink(AppRoute.Browser("https://my.chsi.com.cn/archive/index.jsp")))
        assertFalse(isSchoolCertificateLink(AppRoute.Browser("https://cjcx.neea.edu.cn/")))
    }

    @Test fun attachmentAndGroupFormsRequestSchoolSessionButOrdinaryWebDoesNot() {
        val ordinary = mutableListOf<String>()
        val schoolSession = mutableListOf<String>()
        val expected = "${SsActivityApi.ACTIVITY_INDEX}#/hdxq?HDDM=a%26b%3D1"
        for (action in listOf(null, SsApplyMode.ATTACHMENT, SsApplyMode.ONE_CLICK, SsApplyMode.GROUP)) {
            openActivityWeb("a&b=1", action, { ordinary.add(it) }, { schoolSession.add(it) })
        }
        assertEquals(listOf(expected, expected), ordinary)
        assertEquals(listOf(expected, expected), schoolSession)
    }
}
