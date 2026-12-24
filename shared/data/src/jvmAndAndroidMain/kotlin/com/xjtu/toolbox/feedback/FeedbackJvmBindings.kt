package com.xjtu.toolbox.feedback

import com.xjtu.toolbox.network.HttpClients
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

private val JSON = "application/json; charset=utf-8".toMediaType()

private val client: OkHttpClient by lazy {
    HttpClients.base.newBuilder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
}

internal actual suspend fun feedbackRequest(
    url: String,
    body: String?,
    headers: Map<String, String>,
): Pair<Int, String> {
    val request = Request.Builder().url(url).apply {
        headers.forEach { (name, value) -> header(name, value) }
        if (body != null) post(body.toRequestBody(JSON))
    }.build()
    return client.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
}
