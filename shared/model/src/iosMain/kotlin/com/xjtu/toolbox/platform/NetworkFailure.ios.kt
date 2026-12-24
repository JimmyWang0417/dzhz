package com.xjtu.toolbox.platform

/**
 * iOS：Ktor Darwin 引擎把 NSError 包进异常，Kotlin 侧只能看到类名与消息，
 * 所以按 NSURLErrorDomain 的错误码（消息里的 `Code=-1009`）与类名尽力分类。
 * TODO 真机验证消息格式；必要时在 :shared:network 里依赖 DarwinHttpRequestException 取 origin.code。
 */
actual fun classifyNetworkFailure(e: Throwable): NetworkFailure? {
    var cur: Throwable? = e
    var depth = 0
    while (cur != null && depth++ < 6) {
        val code = CODE.find(cur.message.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
        if (code != null) codeToFailure(code)?.let { return it }
        val name = cur::class.simpleName.orEmpty()
        when {
            name.contains("Timeout", true) -> return NetworkFailure.TIMEOUT
            name.contains("SSL", true) || name.contains("Tls", true) -> return NetworkFailure.TLS
        }
        cur = cur.cause
    }
    val name = e::class.simpleName.orEmpty()
    return if (name.contains("IOException") || name.contains("DarwinHttpRequest")) NetworkFailure.IO else null
}

private val CODE = Regex("""Code=(-?\d+)""")

private fun codeToFailure(code: Int): NetworkFailure? = when (code) {
    -1003, -1009 -> NetworkFailure.NO_HOST // 找不到主机 / 未联网
    -1001 -> NetworkFailure.TIMEOUT
    -1004 -> NetworkFailure.REFUSED
    in -1206..-1200 -> NetworkFailure.TLS // -1200 SSL 错误 … -1206 需要客户端证书
    -1005, -1008, -1017, -1018, -1021 -> NetworkFailure.IO // 连接中断 / 响应异常
    else -> null
}
