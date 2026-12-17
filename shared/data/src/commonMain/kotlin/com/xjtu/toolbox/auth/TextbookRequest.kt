package com.xjtu.toolbox.auth

/** The original textbook service reads text with GET or with its search form. */
internal fun interface TextbookRequest {
    suspend fun read(url: String, headers: Map<String, String>, form: List<Pair<String, String>>?): String
}

internal suspend fun textbookPage(
    request: TextbookRequest,
    url: String,
    headers: Map<String, String>,
    form: List<Pair<String, String>>? = null,
): String {
    var body = request.read(url, headers, form)
    repeat(PortalRedirect.MAX_ROUNDS) {
        if (!PortalRedirect.needsLogin(body)) return body
        if (!PortalRedirect.follow(body, "textbook") { request.read(it, emptyMap(), null) }) {
            throw AuthExpiredException("教材")
        }
        body = request.read(url, headers, form)
    }
    if (PortalRedirect.needsLogin(body)) throw AuthExpiredException("教材")
    return body
}
