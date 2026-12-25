package com.xjtu.toolbox.browser

import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.Url
import io.ktor.http.decodeURLQueryComponent

/** 对外（复制、分享、交给外部浏览器）用的地址：WebVPN 代理地址换回原始地址。 */
fun shareableUrl(url: String, codec: WebVpnCodec): String =
    codec.fromVpnUrl(url)?.takeIf { it.isNotBlank() } ?: url

/** Display only. Never authorize navigation or cookies based on the unwrapped label. */
internal fun browserDisplayHost(url: String, codec: WebVpnCodec): String =
    browserHost(shareableUrl(url, codec)).removePrefix("www.")

/** Clean outgoing actions only. Session setup, history and actual page loads keep their original URL. */
fun browserActionUrl(url: String, codec: WebVpnCodec): String =
    stripSportsLaunch(shareableUrl(url, codec))

/** Reject private links before redaction so removing a token cannot make one eligible. */
fun browserPublicActionUrl(url: String, codec: WebVpnCodec): String? =
    browserPublicActionUrl(shareableUrl(url, codec))?.let(::stripSportsLaunch)

private val launchFields = setOf(
    "timestamp", "nonce", "uid", "card_id", "login_type", "school_id", "student_num", "user_type", "token", "sign",
)

private fun stripSportsLaunch(raw: String): String {
    val url = runCatching { Url(raw) }.getOrNull() ?: return raw
    if (!url.host.equals("tyxylp.xjtu.edu.cn", ignoreCase = true) ||
        !(url.encodedPath.startsWith("/bdlp_h5_fitness_test/") || url.encodedPath.startsWith("/v3/index.php/"))) {
        return raw
    }
    // Compare decoded names, keeping the spelling, order and repeated values of unrelated parameters.
    fun sensitive(pair: String): Boolean {
        val name = runCatching { pair.substringBefore('=').decodeURLQueryComponent() }.getOrNull() ?: return true
        return name.lowercase() in launchFields
    }
    val page = raw.substringBefore('#')
    val query = page.substringAfter('?', "").split('&').filterNot(::sensitive).joinToString("&")
    // The run page puts its launch payload after the hash route's question mark.
    val route = raw.substringAfter('#', "").substringBefore('?')
    return buildString {
        append(page.substringBefore('?'))
        if (query.isNotEmpty()) append('?').append(query)
        if (route.isNotEmpty() && route.split('&').none(::sensitive)) append('#').append(route)
    }
}
