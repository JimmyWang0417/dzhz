package com.xjtu.toolbox.auth

import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.ss.SsActivityEndpoint
import com.xjtu.toolbox.ss.SsActivityRequest
import com.xjtu.toolbox.ss.activityCall
import com.xjtu.toolbox.venue.PendingOrder
import com.xjtu.toolbox.venue.VenueApi
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 场馆会话失效时，站点把请求带去它自己的登录页（用户名密码表单，不是统一认证）。
 * 认不出来的话订单页会把登录页当数据解析，用户看到的是一堆网页文字（#场馆订单）。
 */
class VenueSessionAuthTest {

    private fun response(url: String, body: String, code: Int = 200, contentType: String = "text/html;charset=utf-8") =
        Response.Builder()
            .request(Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1).code(code).message("")
            .header("Content-Type", contentType)
            .body(body.toResponseBody(contentType.toMediaType()))
            .build()

    private val session = VenueSession()

    @Test
    fun 停在场馆站自己的登录页算登录失效() {
        val r = response("http://202.117.17.144:8080/web/login/pre.html?continueurl=http://202.117.17.144:8080/web/yyuser/searchorder.html", "<title>登录</title>")
        assertTrue(session.isAuthFailureResponse(r, "<title>登录</title>"))
    }

    @Test
    fun 场馆和第二课堂提交均使用一次性请求体并直接交回登录失效() = runBlocking<Unit> {
        val sent = mutableListOf<String>()
        val backend = SessionBackend(
            AccessMode.NORMAL,
            PersistentCookieJar("venue-fixture-${java.util.UUID.randomUUID()}"),
            SiteSnapshots(EmptyStore),
            webVpnInterceptor = Interceptor { chain ->
                val request = chain.request()
                assertTrue(request.body?.isOneShot() == true)
                sent += request.url.toString()
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(307).message("redirect")
                    .header("Location", "https://login.xjtu.edu.cn/cas/login")
                    .body("".toResponseBody()).build()
            },
        )
        session.bind(backend)
        val venue = VenueApi(session)
        assertFailsWith<AuthExpiredException> { venue.submitBooking(1, PendingOrder("{}"), "fixture", "[]") }
        assertFailsWith<AuthExpiredException> { venue.cancelOrder("fixture") }
        val ss = SsSession()
        ss.bind(backend)
        val actions = listOf(SsActivityEndpoint.CHECK, SsActivityEndpoint.APPLY,
            SsActivityEndpoint.CANCEL, SsActivityEndpoint.SIGN)
        for (action in actions) {
            assertFailsWith<AuthExpiredException> { ss.activityCall(SsActivityRequest(action, "{}")) }
        }
        assertEquals(listOf(VenueEndpoint.BOOK.url, VenueEndpoint.CANCEL.url) + actions.map { it.url }, sent)
    }

    private object EmptyStore : KeyValueStore {
        override fun getString(key: String): String? = null
        override fun putString(key: String, value: String?) {}
        override fun getBoolean(key: String, default: Boolean) = default
        override fun putBoolean(key: String, value: Boolean) {}
        override fun getInt(key: String, default: Int) = default
        override fun putInt(key: String, value: Int) {}
        override fun getStringSet(key: String): Set<String>? = null
        override fun putStringSet(key: String, value: Set<String>) {}
        override fun remove(key: String) {}
        override fun contains(key: String) = false
        override fun clear() {}
    }

    @Test
    fun 写请求不跟随跳转也能识别登录页() {
        val ss = SsSession()
        val dzpz = DzpzSession()
        for (status in listOf(302, 307, 308)) {
            val order = response(VenueEndpoint.BOOK.url, "", status)
            fun redirect(url: String) = order.newBuilder().header("Location", url).build()
            assertTrue(session.isAuthFailureResponse(redirect("/web/login/pre.html"), null))
            assertFalse(session.isAuthFailureResponse(redirect("/web/order/orderlist.html"), null))
            assertFalse(session.isAuthFailureResponse(redirect("https://other.invalid/web/login/pre.html"), null))
            val cas = "https://login.xjtu.edu.cn/cas/login"
            assertTrue(session.isAuthFailureResponse(redirect(cas), null))
            val certificate = response(DzpzLogin.OS_INFO_URL, "", status).newBuilder()
                .header("Location", "/login/Login.jsp").build()
            assertTrue(dzpz.isAuthFailureResponse(certificate, null))
            assertFalse(dzpz.isAuthFailureResponse(certificate.newBuilder().header("Location", "/done").build(), null))
            val activity = response(SsLogin.APP_INDEX, "", status).newBuilder().header("Location", cas).build()
            assertTrue(ss.isAuthFailureResponse(activity, null))
            assertFalse(ss.isAuthFailureResponse(activity.newBuilder().header("Location", "/done").build(), null))
        }
    }

    @Test
    fun 正常的订单数据和业务页不算() {
        val json = response("http://202.117.17.144:8080/web/yyuser/searchorder.html?page=1", """[{"orderid":"1"}]""", contentType = "text/plain;charset=UTF-8")
        assertFalse(session.isAuthFailureResponse(json, """[{"orderid":"1"}]"""))
        val page = response("http://202.117.17.144:8080/web/order/orderlist.html", "<title>订单</title>")
        assertFalse(session.isAuthFailureResponse(page, "<title>订单</title>"))
    }
}