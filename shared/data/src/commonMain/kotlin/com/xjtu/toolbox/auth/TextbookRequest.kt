// l10n-ignore-file
package com.xjtu.toolbox.auth

/** 原版教材服务通过 GET 或检索表单读取文本响应。 */
internal fun interface TextbookRequest {
    suspend fun read(url: String, headers: Map<String, String>, form: List<Pair<String, String>>?): String
}

/** 状态码不对就抛，界面要能分清「没搜到」和「没搜成」。 */
internal fun textbookReader(site: SiteChannel) = TextbookRequest { url, headers, form ->
    decodeCampusText(site.read(CasRequest(url, headers, form)).requireSuccess().bytes)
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
