package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import java.net.URLEncoder
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

actual typealias AttendanceSite = SiteSession

internal actual suspend fun AttendanceSite.readAttendance(
    endpoint: AttendanceRead, jsonBody: String?,
): Pair<Int, String> {
    val request = Request.Builder().url(KqHttp.buildUrl(this, endpoint.path))
    if (jsonBody != null) request.post(jsonBody.toRequestBody("application/json".toMediaType()))
    return executeQuery(request.build()).use { it.code to it.body.string() }
}

/** 当前会话所属考勤站的根地址。本科和研究生是两套域名，不能写死。 */
internal fun KqHttp.baseOf(site: SiteSession): String =
    (site as? com.xjtu.toolbox.auth.AttendanceSession)?.baseUrl()
        ?: AttendanceLogin.BASE_URL

internal fun KqHttp.buildUrl(site: SiteSession, path: String, query: Map<String, String> = emptyMap()): String {
    val base = baseOf(site) + path
    val plain = if (query.isEmpty()) base else {
        val q = query.entries.joinToString("&") { (k, v) ->
            "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
        }
        "$base?$q"
    }
    // 基址存的是原始域名；校外要经网关才够得着，在这里统一改写。
    // 漏掉这一步的话登录走了网关、业务请求还在直连，照样连不上。
    return if (site.currentAccessMode == com.xjtu.toolbox.auth.AccessMode.WEBVPN) {
        com.xjtu.toolbox.webvpn.WebVpnUtil.getVpnUrl(plain)
    } else {
        plain
    }
}
