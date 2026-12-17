package com.xjtu.toolbox.ss

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.FormBody
import okhttp3.Request

typealias SsActivitySite = SiteSession

internal suspend fun SsActivitySite.activityCall(query: SsActivityRequest): Pair<Int, String> {
    val builder = Request.Builder().url(query.url)
    query.headers.forEach { (name, value) -> builder.header(name, value) }
    val request = builder.post(FormBody.Builder().add("data", query.data).build()).build()
    return executeWithReAuth(request).use { it.code to it.body.string() }
}

internal suspend fun SsActivitySite.activityCover(url: String, referer: String): ByteArray? =
    client.newCall(Request.Builder().url(url).header("Referer", referer).build()).execute().use { r ->
        r.body.bytes().takeIf { r.isSuccessful && r.header("Content-Type")?.startsWith("image") == true }
    }
