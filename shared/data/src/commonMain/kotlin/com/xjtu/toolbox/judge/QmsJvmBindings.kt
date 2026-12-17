package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.SiteSession
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

typealias QmsSite = SiteSession

internal suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String> {
    val req = Request.Builder().url(query.url)
    query.headers.forEach { (key, value) -> req.header(key, value) }
    req.method(query.method, query.json?.toRequestBody("application/json".toMediaType()))
    return executeWithReAuth(req.build()).use { it.code to it.body.string() }
}
