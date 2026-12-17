package com.xjtu.toolbox.auth

import com.xjtu.toolbox.webvpn.WebVpnUtil
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 经 WebVPN 代理时，各站的认证失效判定按还原后的原站路径/网关登录页识别。 */
class GatewayAuthResponseTest {

    private fun response(url: String, code: Int = 200, contentType: String? = null): Response {
        val builder = Response.Builder()
            .request(Request.Builder().url(url).build())
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("OK")
        if (contentType != null) builder.header("Content-Type", contentType)
        return builder.build()
    }

    @Test
    fun `originalPath 经网关时还原原站路径，直连原样返回`() {
        val direct = "https://qms.xjtu.edu.cn/api/quality/my/tasks?planStatus=IN_PROGRESS".toHttpUrl()
        assertEquals("/api/quality/my/tasks", WebVpnUtil.originalPath(direct))
        val proxied = WebVpnUtil.getVpnUrl("http://202.117.17.144:8080/web/login/pre.html?back=1").toHttpUrl()
        assertTrue(proxied.encodedPath.startsWith("/http-8080/"))
        assertEquals("/web/login/pre.html", WebVpnUtil.originalPath(proxied))
    }

    @Test
    fun `场馆经网关拿到自己的登录页仍算认证失效`() {
        val url = WebVpnUtil.getVpnUrl("http://202.117.17.144:8080/web/login/pre.html")
        assertTrue(VenueSession().isAuthFailureResponse(response(url), null))
    }

    @Test
    fun `评教经网关的 api 接口回 HTML 仍算认证失效`() {
        val url = WebVpnUtil.getVpnUrl(QmsSession.TASKS_API)
        assertTrue(QmsSession().isAuthFailureResponse(response(url, contentType = "text/html; charset=utf-8"), null))
    }

    @Test
    fun `学堂拿到网关登录页算认证失效，但 403 没有权限仍是业务拒绝`() {
        val lms = LmsSession()
        assertTrue(
            lms.isAuthFailureResponse(response("https://webvpn.xjtu.edu.cn/login"), "<html>登录</html>"),
        )
        assertFalse(
            lms.isAuthFailureResponse(
                response("https://lms-new.xjtu.edu.cn/api/uploads/1/blob", code = 403),
                "没有权限",
            ),
        )
    }
}
