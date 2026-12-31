package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CasResponse
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.casCall
import com.xjtu.toolbox.auth.executeBusinessRequest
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

internal actual suspend fun SsProfileSite.profileCall(request: CasRequest): CasResponse {
    val transport = if (request.form == null) client else
        client.newBuilder().followRedirects(false).followSslRedirects(false).build()
    return transport.casCall(request)
}
