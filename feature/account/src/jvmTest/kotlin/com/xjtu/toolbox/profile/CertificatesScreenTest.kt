package com.xjtu.toolbox.profile

import com.xjtu.toolbox.home.EnrollmentCertificate
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CertificatesScreenTest {
    @Test fun onlyFourFixedPublicEntriesOfferTheSystemBrowser() {
        val expected = listOf(
            "https://my.chsi.com.cn/archive/bab/xj/show.action",
            "https://my.chsi.com.cn/archive/rzbg/index.action",
            "https://my.chsi.com.cn/archive/index.jsp",
            "https://cjcx.neea.edu.cn/",
        )
        val entries = proofGroups.flatMap { it.items }.map { it.route }
        assertEquals(expected, entries.mapNotNull(::publicCertificateUrl))
        for (url in expected) {
            val route = AppRoute.Browser(url)
            assertFalse(isSchoolCertificateLink(route))
            assertEquals(if (url == expected.last()) "https://cjcx.neea.edu.cn" else "https://my.chsi.com.cn",
                publicCertificateDownloadOrigin(url))
            assertNull(publicCertificateUrl(route.copy(then = url)))
            for (changed in listOf(
                "$url?ticket=synthetic", "$url#token=synthetic", "${url}other",
                url.replace("https://", "http://"), url.replace(".cn/", ".cn.example/"),
            )) {
                assertNull(publicCertificateUrl(AppRoute.Browser(changed)))
                assertNull(publicCertificateDownloadOrigin(changed))
            }
        }
    }

    @Test fun schoolFormsAndNativeTranscriptStayOnTheirOriginalRoutes() {
        assertNull(publicCertificateUrl(AppRoute.Transcript))
        for (url in EnrollmentCertificate.entries.map { it.url } + EnrollmentCertificate.HOME) {
            val route = AppRoute.Browser(url)
            assertTrue(isSchoolCertificateLink(route))
            assertNull(publicCertificateUrl(route))
            assertNull(publicCertificateDownloadOrigin(url))
        }
    }
}
