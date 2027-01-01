package com.xjtu.toolbox.auth

import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.ss.SsProfileApi
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.*
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.test.*

class SsOriginsTest {
    private val vpn = CampusWebVpnCodec { key, bytes, decrypt ->
        Cipher.getInstance("AES/CFB/NoPadding").apply {
            init(if (decrypt) Cipher.DECRYPT_MODE else Cipher.ENCRYPT_MODE,
                SecretKeySpec(key, "AES"), IvParameterSpec(key))
        }.doFinal(bytes)
    }
    private val policy = SsOrigins(vpn)
    private val sys = "https://ss.xjtu.edu.cn/xsfw/sys"

    private fun checkTarget(address: String, post: Boolean) {
        val url = Url(address)
        val wire = assertNotNull(policy.wire(url))
        assertEquals(WebVpnUrl.INSTITUTION, wire.host)
        assertEquals(url, policy.logical(wire))
        assertEquals(post, policy.canPost(url))
    }

    @Test fun loginRoleAndActivityFormsKeepTheirOwnMethodsAndHeaders() {
        assertFalse(LoginType.SS.followsNetworkByDefault)
        checkTarget(SsLogin.APP_INDEX, false)
        checkTarget("https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?code=fixture", false)
        checkTarget("$sys/pubauthapp/callback.do?code=fixture", false)
        checkTarget("https://login.xjtu.edu.cn/cas/oauth2.0/authorize?client_id=1707", true)
        checkTarget("$sys/swpubapp/MobileCommon/getSelRoleConfig.do", true)
        checkTarget("$sys/swpubapp/MobileCommon/getMenuInfo.do", true)
        for (endpoint in SsActivityEndpoint.entries) {
            val query = SsActivityRequest(endpoint, "{}")
            checkTarget(query.request.url, true)
            assertEquals(listOf("data" to "{}"), query.request.form)
            assertEquals(endpoint.name in setOf("LIST", "DETAIL", "MINE"), query.readOnly)
            assertEquals(vpn.toVpnUrl(SsLogin.APP_INDEX), policy.header("Referer", query.request.headers.getValue("Referer")))
            assertEquals("XMLHttpRequest", policy.header("X-Requested-With", "XMLHttpRequest"))
            assertNull(policy.wire(Url(query.request.url + "?extra=1")))
        }
        assertNull(policy.header("Cookie", "other=fixture"))
        assertNull(policy.header("Authorization", "fixture"))
        val role = Url(SsLogin.MENU_INFO)
        assertFailsWith<CasOriginRejected> {
            policy.redirectHeaders(role, assertNotNull(policy.wire(role)),
                headersOf(HttpHeaders.Location, SsActivityEndpoint.APPLY.url))
        }
    }

    @Test fun profileOnlyAllowsItsStudentRoleAndSharedModules() {
        checkTarget("$sys/jbxxapp/*default/index.do", false)
        checkTarget("$sys/swpubapp/indexmenu/getAppConfig.do?appId=123&appName=jbxxapp", true)
        checkTarget("$sys/funauthapp/api/changeAppRole/jbxxapp/student-1.do", true)
        checkTarget("$sys/swpubapp/userinfo/setXgCommonAppRole.do", true)
        checkTarget("$sys/jbxxapp/modules/infoStudent/getStuFieldSet.do", true)
        for (part in SsProfileApi.Part.entries) {
            checkTarget("$sys/jbxxapp/${part.module}", true)
            checkTarget("$sys/jbxxapp/modules/infoStudent/${part.path}.do", true)
        }
        for (raw in listOf(
            "$sys/swpubapp/indexmenu/getAppConfig.do?appId=123&appName=other",
            "$sys/swpubapp/indexmenu/getAppConfig.do?appId=123&appId=456&appName=jbxxapp",
            "$sys/funauthapp/api/changeAppRole/jbxxapp/path/student.do",
            "$sys/funauthapp/api/changeAppRole/jbxxapp/a%2Fb.do",
            "$sys/swpubapp/MobileCommon/other.do", "$sys/jbxxapp/modules/infoStudent/other.do",
            "https://org.xjtu.edu.cn/openplatform/other", SsLogin.MENU_INFO.replace("ss.", "other."),
            SsLogin.APP_INDEX.replace("https:", "http:"), SsLogin.APP_INDEX.replace(".cn/", ".cn:444/"),
        )) {
            assertNull(policy.wire(Url(raw)))
            assertNull(policy.wire(Url(vpn.toVpnUrl(raw))))
        }
    }

    @Test fun serverSelectedCoverCannotActAsAnApiOrLoginRequest() {
        val cover = SsActivityApi.COVER_URL
        for (raw in listOf("$cover?fileToken=fixture&type=3", "https://ss.xjtu.edu.cn/images/banner.jpg?v=1")) {
            assertTrue(SsOrigins.acceptsCover(Url(raw)))
            checkTarget(raw, false)
        }
        for (raw in listOf(
            "$cover?fileToken=a&fileToken=b&type=3", "$cover?fileToken=a&type=4", "$cover?fileToken=a&type=3&other=1",
            SsLogin.APP_INDEX, SsActivityEndpoint.SIGN.url, "$sys/pubauthapp/file.jpg",
            "https://login.xjtu.edu.cn/cover.jpg", "http://ss.xjtu.edu.cn/cover.jpg",
            "https://user@ss.xjtu.edu.cn/cover.jpg", "https://ss.xjtu.edu.cn:444/cover.jpg",
        )) assertFalse(SsOrigins.acceptsCover(Url(raw)))
    }
}
