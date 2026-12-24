package com.xjtu.toolbox.bulletin

import com.xjtu.toolbox.network.HttpClients
import okhttp3.Request
import java.util.concurrent.TimeUnit

private val client = HttpClients.base.newBuilder()
    .connectTimeout(8, TimeUnit.SECONDS)
    .readTimeout(8, TimeUnit.SECONDS)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

internal actual suspend fun readBulletin(request: BulletinFileRequest): BulletinFileBody? {
    val builder = Request.Builder().url(request.url)
    request.headers.forEach { (header, value) -> builder.header(header, value) }
    return client.newCall(builder.build()).execute().use { response ->
        request.readResponse(response.code) { response.body?.string().orEmpty() }
    }
}
