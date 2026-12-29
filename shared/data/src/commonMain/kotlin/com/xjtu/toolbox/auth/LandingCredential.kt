package com.xjtu.toolbox.auth

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodedPath

/**
 * 登录跳转落地的网址里带着的凭证（一网通办的 `ticket`、移动教务的 `token`），经 WebVPN 的先还原；没有返回 null。
 *
 * 只核对和安全有关的：域名必须是 [host]、端口是网页的默认端口、网址里没有夹带账号；[secure] 时必须是 https。
 * 跳到这个站的哪一页、网址剩下的部分怎么拼，由学校决定，随时会改（移动教务就从 `app/index` 换到了 `app/mobile`），不核对。
 * 同一个凭证出现两次算一个；出现两个不一样的，不知道该信哪个，不取。
 */
internal fun landingCredential(url: CasUrl, host: String, name: String, secure: Boolean): String? {
    val plain = casPlainUrl(url).toString()
    val target = runCatching { Url(plain) }.getOrNull() ?: return null
    if (!target.host.equals(host, ignoreCase = true) || target.user != null || target.password != null) return null
    if (target.protocol != URLProtocol.HTTPS && (secure || target.protocol != URLProtocol.HTTP)) return null
    if (target.port != 80 && target.port != 443) return null
    return Regex("[?&#]${Regex.escape(name)}=([^&#]*)").findAll(plain).map { it.groupValues[1] }
        .filter { it.isNotBlank() && it.none(Char::isISOControl) }.distinct().singleOrNull()
}

/** 日志用：落在哪个站的哪个路径、带了哪些参数。只有参数名，没有值。 */
internal fun landingShape(url: CasUrl): String {
    val plain = casPlainUrl(url).toString()
    val target = runCatching { Url(plain) }.getOrNull() ?: return "网址解析不了" // l10n-ignore
    val names = Regex("[?&#]([A-Za-z0-9_.-]{1,24})=").findAll(plain).map { it.groupValues[1] }.toList()
    return "${target.protocol.name}://${target.host}:${target.port}${target.encodedPath.substringBefore(';')} 参数=$names" + // l10n-ignore
        (if ('#' in plain) " 带#" else "") + if (plain != url.toString()) " 经网关" else "" // l10n-ignore
}

/** 一路跳过来的每一站，从最后一站往回。 */
internal fun landingTrail(response: CasResponse): String =
    response.casLandingUrls().map(::landingShape).distinct().take(8).joinToString(" ← ")

internal fun String.decodedCredential(): String = runCatching { decodeURLQueryComponent() }.getOrDefault(this)
