package com.xjtu.toolbox.judge

import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.toOkHttpRequest

actual typealias QmsSite = SiteSession

internal actual suspend fun QmsSite.requestQms(query: QmsRequest): Pair<Int, String> {
    // 撤回只是把状态设回草稿，重复一次结果一样，登录失效时可以重登重放；提交答卷不重放
    val replayable = query.readOnly || query.method == QmsProtocol.recall.method
    val request = query.request.toOkHttpRequest(oneShot = !replayable)
    val wire = request.newBuilder().method(query.method, request.body).build()
    return executeWithReAuth(wire, replayOnAuthFailure = replayable).use { it.code to it.body.string() }
}
