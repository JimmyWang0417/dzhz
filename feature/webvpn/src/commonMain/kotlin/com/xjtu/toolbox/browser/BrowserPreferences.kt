package com.xjtu.toolbox.browser

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.WebVpnCodec
import io.ktor.http.URLProtocol
import io.ktor.http.Url

fun browserHost(url: String): String {
    if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) return ""
    return runCatching { Url(url).host.lowercase() }.getOrDefault("")
}

/** The same per-site dark preference is used by both mobile renderers. */
object BrowserPreferences {
    const val PRECISE_LOCATION_REQUIRED = "请在应用设置中允许精确定位，再重试网页定位"
    const val CAMPUS_DOMAIN = "xjtu.edu.cn"
    const val DESKTOP_WIDTH = 1280

    /** Match the trusted origin, including explicit default ports and case-insensitive DNS names. */
    fun matchesDownloadOrigin(url: String, origin: String): Boolean {
        if (!url.startsWith("https://", ignoreCase = true) ||
            url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
        val authority = url.drop(8).takeWhile { it != '/' && it != '?' && it != '#' }.lowercase()
        if (!origin.startsWith("https://") || authority.isEmpty()) return false
        val host = origin.drop(8)
        return host.isNotEmpty() && (authority == host || authority == "$host:443")
    }

    fun isDirectoryHost(host: String) = host == "xjtu-links.com" || host == "www.xjtu-links.com"

    fun pageHint(host: String?): String? =
        if (isWeChatMiniProgramHost(host))
            "小程序链接请用外部浏览器打开" else null

    fun isCampusHost(host: String, includeRoot: Boolean = true): Boolean =
        (includeRoot && host == CAMPUS_DOMAIN) || host.endsWith(".$CAMPUS_DOMAIN")

    /** Only normal school pages can advance a gateway login. Never upgrade an external browsing context. */
    fun allowsGatewayLogin(entry: String, restricted: Boolean): Boolean {
        if (restricted || !entry.startsWith("https://", ignoreCase = true) ||
            entry.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
        val url = runCatching { Url(entry) }.getOrNull() ?: return false
        return url.user == null && url.password == null && url.port == 443 && isCampusHost(url.host.lowercase())
    }

    private val sites by lazy { keyValueStore("browser_dark_sites") }
    private const val hostsKey = "__hosts"
    private val signInHosts = setOf(
        "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "identity1.xjtu.edu.cn", "org.xjtu.edu.cn",
    )

    /** Electronic certificates use a fixed desktop form. This is a rendering preference only. */
    fun desktopByDefault(url: String, vpn: WebVpnCodec? = null): Boolean {
        val host = browserHost(if (vpn == null) url else shareableUrl(url, vpn))
        val site = "dzpz.$CAMPUS_DOMAIN"
        return host == site || host.endsWith(".$site")
    }

    fun darkChoice(url: String, darkTheme: Boolean, enabled: Boolean): Boolean? =
        enabled.takeIf { darkTheme && url.startsWith("http") && !shouldSkip(url) }

    fun enabled(url: String?): Boolean = when (sites.getString(browserHost(url.orEmpty()))) {
        "on" -> true
        "off" -> false
        else -> SettingsStore().browserFollowDark
    }

    fun setEnabled(url: String?, enabled: Boolean) {
        val host = browserHost(url.orEmpty()).takeIf { it.isNotBlank() && it != hostsKey } ?: return
        val follow = SettingsStore().browserFollowDark
        val value = if (enabled == follow) null else if (enabled) "on" else "off"
        sites.putString(host, value)
        val hosts = overriddenHosts().toMutableSet()
        if (value == null) hosts.remove(host) else hosts.add(host)
        sites.putString(hostsKey, hosts.joinToString(",").ifEmpty { null })
    }

    fun shouldSkip(url: String?): Boolean {
        val raw = url.orEmpty().lowercase()
        return raw.isBlank() || raw == "about:blank" || browserHost(raw) in signInHosts ||
            "captcha" in raw || "geetest" in raw
    }

    fun overrides(enabled: Boolean): List<String> =
        overriddenHosts().filter { sites.getString(it) == if (enabled) "on" else "off" }

    private fun overriddenHosts(): List<String> =
        sites.getString(hostsKey).orEmpty().split(',').filter { it.isNotBlank() }
}

/** Never forward a sign-in page or an address with a known session field out of the browser. */
fun browserPublicActionUrl(raw: String): String? {
    if (!raw.startsWith("https://", ignoreCase = true) || BrowserPreferences.shouldSkip(raw)) return null
    val url = runCatching { Url(raw) }.getOrNull() ?: return null
    if (url.protocol != URLProtocol.HTTPS || url.user != null || url.password != null || isBrowserAuthHop(raw)) return null
    val reserved = setOf("ticket", "code", "state", "token", "sign", "signature", "session", "sid", "access_token")
    val fragment = url.fragment.substringAfter('?')
    val fragmentContainsSession = fragment.split('&').any { it.substringBefore('=').lowercase() in reserved }
    return raw.takeUnless { fragmentContainsSession || url.parameters.names().any { it.lowercase() in reserved } }
}

/** Only a direct tap may leave the directory. No login parameters are forwarded. */
fun directoryCampusLink(source: String, target: String): String? {
    if (target.length !in 1..8192 || !source.startsWith("https://") ||
        !BrowserPreferences.isDirectoryHost(browserHost(source))) return null
    return publicCampusDestination(target)
}

internal fun publicCampusDestination(target: String): String? {
    if (target.length !in 1..8192) return null
    if (!target.startsWith("https://") || target.any { it.isISOControl() || it.isWhitespace() || it == '\\' }) return null
    val host = browserHost(target)
    if (!BrowserPreferences.isCampusHost(host, includeRoot = false)) return null
    val authority = target.substringAfter("https://").substringBefore('/').lowercase()
    if (host != authority || !host.split('.').all { label ->
            label.length in 1..63 && !label.startsWith('-') && !label.endsWith('-') &&
                label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }
        }) return null
    return browserPublicActionUrl(target)
}

/** In-memory only. Scope one instance to a signed-in session. Equal routes may be distinct visits. */
class BrowserReturnPositions {
    private class Position(val page: Any, val owner: Any, val url: String)
    private val positions = mutableListOf<Position>()

    fun retain(stack: List<Any>) {
        positions.removeAll { position -> stack.none { it === position.page } }
    }

    fun save(page: Any, owner: Any, url: String) {
        positions.removeAll { it.page === page }
        browserPublicActionUrl(url)?.let { positions.add(Position(page, owner, it)) }
    }

    fun take(page: Any, owner: Any): String? {
        val index = positions.indexOfFirst { it.page === page }
        if (index < 0) return null
        return positions.removeAt(index).takeIf { it.owner === owner }?.url
    }
}
