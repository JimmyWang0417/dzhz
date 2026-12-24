package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.toOkHttpRequest

actual typealias QmsSite = SiteSession

internal actual suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String> {
    val request = query.request.toOkHttpRequest(oneShot = !query.readOnly)
    val wire = request.newBuilder().method(query.method, request.body).build()
    return executeWithReAuth(wire, replayOnAuthFailure = query.readOnly).use { it.code to it.body.string() }
}
