package com.xjtu.toolbox.browser

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import io.ktor.http.URLProtocol
import io.ktor.http.Url

fun browserHost(url: String): String {
    if (!url.startsWith("https://", ignoreCase = true) && !url.startsWith("http://", ignoreCase = true)) return ""
    return runCatching { Url(url).host.lowercase() }.getOrDefault("")
}

/** The same per-site dark preference is used by both mobile renderers. */
object BrowserPreferences {
    const val CAMPUS_DOMAIN = "xjtu.edu.cn"
    const val DESKTOP_WIDTH = 1280

    fun isCampusHost(host: String, includeRoot: Boolean = true): Boolean =
        (includeRoot && host == CAMPUS_DOMAIN) || host.endsWith(".$CAMPUS_DOMAIN")

    private val sites by lazy { keyValueStore("browser_dark_sites") }
    private const val hostsKey = "__hosts"
    private val signInHosts = setOf(
        "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "identity1.xjtu.edu.cn", "org.xjtu.edu.cn",
    )

    /** Electronic certificates use a fixed desktop form. This is a rendering preference only. */
    fun desktopByDefault(url: String): Boolean = browserHost(url).endsWith("dzpz.$CAMPUS_DOMAIN")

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
