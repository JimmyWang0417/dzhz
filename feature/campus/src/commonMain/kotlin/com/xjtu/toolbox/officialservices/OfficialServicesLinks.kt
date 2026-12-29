package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.browser.isWeChatMiniProgramHost
import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.ktor.http.Url
import io.ktor.http.decodeURLQueryComponent

/** URL 库提供的字段，入口规则在 [officialServiceOpenIssue] 中执行。 */
class OfficialServiceUrl(
    val scheme: String,
    val host: String,
    val encodedPath: String,
    val queryParameter: (String) -> String?,
)

/** 离线目录只展示详情，用户可在详情里主动刷新。专区仍先展示子服务。 */
internal fun OfficialServiceEntry.openIssue(
    cleartextAllowed: (String) -> Boolean,
    parseUrl: (String) -> OfficialServiceUrl?,
): String? = when {
    isZone -> null
    needsRefresh -> listOfNotNull(
        offlineHint?.previous, CampusStrings.current.officialOfflineOpenIssue,
    ).joinToString("\n")
    else -> officialServiceOpenIssue(url, cleartextAllowed, parseUrl)
}

/** 打开前提示微信入口和系统不允许的明文落地地址。 */
fun officialServiceOpenIssue(url: String, cleartextAllowed: (host: String) -> Boolean): String? =
    officialServiceOpenIssue(url, cleartextAllowed, ::parseOfficialServiceUrl)

fun officialServiceOpenIssue(
    url: String,
    cleartextAllowed: (host: String) -> Boolean,
    parseUrl: (String) -> OfficialServiceUrl?,
): String? = officialServiceHint(url, cleartextAllowed, parseUrl)?.warning

internal fun officialServiceHint(
    url: String,
    cleartextAllowed: (host: String) -> Boolean,
    parseUrl: (String) -> OfficialServiceUrl?,
): OfficialServiceHint? {
    val entry = parseUrl(url.trim()) ?: return null
    if ((entry.host.equals("ywtb.xjtu.edu.cn", ignoreCase = true) &&
            entry.encodedPath.startsWith("/dataService/H5/wechart")) ||
        isWeChatMiniProgramHost(entry.host)
    ) {
        return OfficialServiceHint.WECHAT
    }

    val redirect = entry.queryParameter("redirectUri") ?: entry.queryParameter("redirect_uri")
    val landing = redirect?.trim()?.let(parseUrl) ?: entry
    if (landing.scheme == "http" && !cleartextAllowed(landing.host.lowercase())) {
        return OfficialServiceHint.CLEARTEXT
    }
    return null
}

internal fun parseOfficialServiceUrl(url: String): OfficialServiceUrl? {
    if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) return null
    val parsed = runCatching { Url(url) }.getOrNull()?.takeIf { it.host.isNotBlank() } ?: return null
    return OfficialServiceUrl(parsed.protocol.name, parsed.host, parsed.encodedPath, parsed::queryValue)
}

/** 查询键区分大小写，重名时取首项，与原目录入口的 URL 约定一致。 */
private fun Url.queryValue(name: String): String? {
    for (parameter in encodedQuery.split('&')) {
        val key = parameter.substringBefore('=')
        val decodedKey = runCatching { key.decodeURLQueryComponent(plusIsSpace = true) }.getOrNull()
        if (decodedKey == name) {
            val separator = parameter.indexOf('=')
            if (separator < 0) return null
            val value = parameter.substring(separator + 1)
            return runCatching { value.decodeURLQueryComponent(plusIsSpace = true) }.getOrNull()
        }
    }
    return null
}
