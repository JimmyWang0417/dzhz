package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.casCall
import com.xjtu.toolbox.auth.executeBusinessRequest
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

actual typealias SsActivitySite = SiteSession

internal actual suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String> = withContext(Dispatchers.IO) {
    executeBusinessRequest(query.request, query.readOnly, replayOnExpired = query.replayOnExpired).use { it.code to it.body.string() }
}

internal actual suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray? = withContext(Dispatchers.IO) {
    client.newCall(Request.Builder().url(url).header("Referer", referer).build()).execute().use { r ->
        r.body.bytes().takeIf { r.isSuccessful && r.header("Content-Type")?.startsWith("image") == true }
    }
}

actual typealias SsProfileSite = SiteSession

/**
 * 学工应用的登录与活动报名分开失效，会话探活只看后者。所以打开首页走带重登的出口，退回统一认证时补登一次。
 * 表单请求不重登：学校会用 403 拒绝个别栏目，那不是登录失效。
 */
internal actual suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse =
    if (request.form == null) executeWithReAuth(request.toOkHttpRequest())
    else client.newBuilder().followRedirects(false).followSslRedirects(false).build().casCall(request)
