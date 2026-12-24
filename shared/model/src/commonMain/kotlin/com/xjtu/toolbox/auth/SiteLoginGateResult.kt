package com.xjtu.toolbox.auth

/** 一次站点登录的展示结果。成功时 [error] 为 null，失败时可带网关冷却秒数。 */
class SiteLoginGateResult(val error: String?, val retryAfterSeconds: Long = 0L) {
    val ok: Boolean get() = error == null
}
