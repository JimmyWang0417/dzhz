package com.xjtu.toolbox.browser

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.VenueLogin
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class VenueBrowserTargetTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val login = VenueLogin.VENUE_OAUTH_URL
    private val home = VenueLogin.PAY_BASE_URL + "/index.html"
    private val payment = VenueLogin.PAY_BASE_URL + "/pay/show.html?id=A%2F1+2"
    private val destination = BrowserDestination(login, payment)

    @Test fun bothGatewayTargetsPreserveTheOriginalUrlsAndOrderEncoding() {
        assertEquals(LoginType.VENUE, destination.site)
        val targets = destination.resolve(true, vpn)
        assertTrue(targets.url.startsWith("https://${WebVpnUrl.INSTITUTION}/https/"))
        assertTrue(targets.then.startsWith("https://${WebVpnUrl.INSTITUTION}/http-8080/"))
        assertEquals(login, vpn.fromVpnUrl(targets.url))
        assertEquals(payment, vpn.fromVpnUrl(targets.then))
        assertTrue(targets.then.endsWith("/web/pay/show.html?id=A%2F1+2"))
    }

    @Test fun malformedOrderCannotSendTheBrowserToAnUnrelatedDestination() {
        for (invalid in listOf(
            payment.substringBefore("id=") + "id=",
            "$payment&redirect=other", "$payment#fragment", "$payment%ZZ",
            payment.replace("202.117.17.144", "other.xjtu.edu.cn"),
        )) {
            val targets = BrowserDestination(login, invalid).resolve(true, vpn)
            assertTrue(targets.then.isEmpty())
            assertFalse(targets.canContinue(vpn.toVpnUrl(home)))
        }
    }

    @Test fun onlyTheVenueHomeOnTheSelectedTransportAllowsContinuation() {
        val direct = destination.resolve(false, vpn)
        assertEquals(login, direct.url)
        assertEquals(payment, direct.then)
        val gateway = destination.resolve(true, vpn)
        val wrappedHome = vpn.toVpnUrl(home)
        assertFalse(direct.canContinue(wrappedHome))
        assertFalse(gateway.canContinue(home))
        for (url in listOf(
            login, payment,
            "https://login.xjtu.edu.cn/cas/login",
            "https://other.xjtu.edu.cn/web/index.html",
            home.replace(":8080", ":8081"),
            home.replace("http://", "https://"),
            VenueLogin.PAY_BASE_URL + "/cas/oauth2url.html?code=fixture",
            VenueLogin.PAY_BASE_URL + "/cas/oauth2url.html?ticket=fixture",
            VenueLogin.PAY_BASE_URL + "/login/pre.html",
            "$home?ticket=fixture",
            "$home?code=fixture&state=1",
        )) {
            assertFalse(direct.canContinue(url), url)
            assertFalse(gateway.canContinue(vpn.toVpnUrl(url)), url)
        }
        for (url in listOf(
            "https://${WebVpnUrl.INSTITUTION}/",
            WebVpnUrl.LOGIN_URL,
            wrappedHome.replace(WebVpnUrl.INSTITUTION, "other.xjtu.edu.cn"),
            wrappedHome.replace("https://", "http://"),
        )) {
            assertFalse(gateway.canContinue(url), url)
        }
        assertTrue(direct.canContinue(home))
        assertTrue(gateway.canContinue(wrappedHome))
    }
}
