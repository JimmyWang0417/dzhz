package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeBusinessRequest
import okhttp3.Request

actual typealias SsActivitySite = SiteSession

internal actual suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String> {
    return executeBusinessRequest(query.request, query.readOnly).use { it.code to it.body.string() }
}

internal actual suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray? =
    client.newCall(Request.Builder().url(url).header("Referer", referer).build()).execute().use { r ->
        r.body.bytes().takeIf { r.isSuccessful && r.header("Content-Type")?.startsWith("image") == true }
    }
