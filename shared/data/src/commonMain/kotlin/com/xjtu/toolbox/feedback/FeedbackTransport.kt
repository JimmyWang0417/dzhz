package com.xjtu.toolbox.feedback

/** 各平台反馈与公告公共请求通道（不携带校园 Cookie 与鉴权信息）。 */
internal expect suspend fun feedbackRequest(
    url: String,
    body: String?,
    headers: Map<String, String> = emptyMap(),
): Pair<Int, String>
