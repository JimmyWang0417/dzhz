package com.xjtu.toolbox.ss

import com.xjtu.toolbox.FakeCampusProxy
import com.xjtu.toolbox.auth.AccessMode
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SessionBackend
import com.xjtu.toolbox.auth.SiteSnapshots
import com.xjtu.toolbox.auth.SsSession
import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.webvpn.WebVpnUtil
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class SsProfileApiJvmTest {
    @Test
    fun casLoginLandingReportsExpiredAuthentication() = runBlocking<Unit> {
        val loginUrl = XJTULogin.LOGIN_URL
        for (url in listOf(loginUrl, WebVpnUtil.getVpnUrl(loginUrl))) {
            assertFailsWith<AuthExpiredException> {
                apiWithLanding(url, 200).load(listOf(SsProfileApi.Part.BASE))
            }
        }
    }

    @Test
    fun upstreamHttpFailureRemainsAReadFailure() = runBlocking<Unit> {
        val failure = assertFailsWith<IOException> {
            apiWithLanding(SsProfileApi.INDEX, 503).load(listOf(SsProfileApi.Part.BASE))
        }
        assertEquals(IOException::class, failure::class)
    }

    private fun apiWithLanding(url: String, status: Int): SsProfileApi {
        FakeCampusProxy.installFakeUpstreams()
        val namespace = "ss-profile-test-${UUID.randomUUID()}"
        val backend = SessionBackend(
            AccessMode.NORMAL,
            PersistentCookieJar(namespace),
            SiteSnapshots(secureKeyValueStore(namespace)),
            webVpnInterceptor = Interceptor { chain ->
                assertEquals(SsProfileApi.INDEX, chain.request().url.toString())
                Response.Builder()
                    .request(chain.request().newBuilder().url(url).build())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("Test response")
                    .body("".toResponseBody())
                    .build()
            },
        )
        return SsProfileApi(SsSession().apply { bind(backend) })
    }
}
