package com.xjtu.toolbox.platform

/**
 * Classifies Ktor/libcurl and POSIX network exceptions across the cause chain into
 * [NetworkFailure] values without pulling platform-specific classes into common code.
 */
internal fun classifyCurlNetworkFailure(e: Throwable): NetworkFailure? {
    var cur: Throwable? = e
    var depth = 0
    while (cur != null && depth++ < 6) {
        classifySingleThrowable(cur)?.let { return it }
        cur = cur.cause
    }
    return null
}

private val CURL_CODE = Regex("""\b(?:curl(?:\s+error|\s+code)?|CURLE_[A-Z_]+)[:=\s(#]*(\d{1,3})\b""", RegexOption.IGNORE_CASE)

private fun classifySingleThrowable(t: Throwable): NetworkFailure? {
    val name = t::class.simpleName.orEmpty().lowercase()
    val msg = t.message.orEmpty()
    val lower = msg.lowercase()

    // Explicit libcurl error names or codes in Ktor CurlHttpRequestException messages.
    val curlCode = CURL_CODE.find(msg)?.groupValues?.get(1)?.toIntOrNull()
    if (curlCode != null) {
        when (curlCode) {
            5, 6 -> return NetworkFailure.NO_HOST // CURLE_COULDNT_RESOLVE_PROXY / HOST
            7 -> return NetworkFailure.REFUSED // CURLE_COULDNT_CONNECT
            28 -> return NetworkFailure.TIMEOUT // CURLE_OPERATION_TIMEDOUT
            35, 51, 53, 54, 58, 59, 60, 64, 66, 77, 80, 82, 83, 90, 91 -> return NetworkFailure.TLS
            18, 52, 55, 56 -> return NetworkFailure.IO // partial file / empty reply / send/recv error
        }
    }

    return when {
        "timeout" in name || "timeout" in lower || "timed out" in lower ||
            "curle_operation_timedout" in lower || "deadline exceeded" in lower -> NetworkFailure.TIMEOUT
        "unknownhost" in name || "couldnt_resolve" in lower || "couldn't resolve" in lower ||
            "could not resolve" in lower || "name or service not known" in lower ||
            "temporary failure in name resolution" in lower || "nodename nor servname" in lower ||
            "network is unreachable" in lower || "no route to host" in lower ||
            "unresolved" in lower && "host" in lower -> NetworkFailure.NO_HOST
        "connectexception" in name || "connection refused" in lower || "econnrefused" in lower ||
            "failed to connect" in lower || "couldnt_connect" in lower || "couldn't connect" in lower -> NetworkFailure.REFUSED
        "ssl" in name || "tls" in name || "certificate" in lower || "handshake" in lower ||
            "ssl" in lower || "tls " in lower || "tls_" in lower || "x509" in lower ||
            "peer certificate" in lower -> NetworkFailure.TLS
        "ioexception" in name || "eofexception" in name || "curlhttprequest" in name ||
            "connection reset" in lower || "broken pipe" in lower || "econnreset" in lower ||
            "empty reply" in lower || "socket closed" in lower || "recv failure" in lower ||
            "send failure" in lower -> NetworkFailure.IO
        else -> null
    }
}
