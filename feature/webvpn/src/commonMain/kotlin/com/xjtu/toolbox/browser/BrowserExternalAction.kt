package com.xjtu.toolbox.browser

import com.xjtu.toolbox.util.decodeUrlComponentOrNull

// URI values use a literal plus. Decode once, then apply the same policy as for plain text.
private fun decodeIntentValue(value: String): String? =
    decodeUrlComponentOrNull(value.replace("+", "%2B"))?.takeUnless { '\uFFFD' in it }

/** A web gesture may prefill the system dial pad. Never pass a URI or service code to it. */
fun browserDialNumber(source: String, target: String): String? {
    if (target.length !in 7..64 || !target.startsWith("tel:", ignoreCase = true)) return null
    if (browserPublicActionUrl(source) == null || !BrowserPreferences.isCampusHost(browserHost(source))) return null
    val number = decodeIntentValue(target.drop(4))?.replace(" ", "")?.replace("-", "") ?: return null
    val digits = number.removePrefix("+")
    return number.takeIf { digits.length in 3..20 && digits.all { it in '0'..'9' } }
}

/** A host without Android intents can follow the web fallback of an explicit browser gesture.
 * Do not launch a package or interpret extras as operations. Use the same public-link checks
 * as directory navigation, followed by the renderer's normal navigation policy.
 */
fun browserIntentFallback(source: String, target: String): String? {
    if (target.length !in 1..8192 || !target.startsWith("intent://", ignoreCase = true) ||
        target.any { it.isISOControl() || it.isWhitespace() || it == '\\' } || !target.endsWith(";end")) return null
    if (browserPublicActionUrl(source) == null ||
        !BrowserPreferences.isCampusHost(browserHost(source), includeRoot = false)) return null
    val marker = "#Intent;"
    if (!target.substringAfter('#', "").startsWith("Intent;") || target.count { it == '#' } != 1) return null
    val fields = target.substringAfter(marker).removeSuffix(";end").split(';')
    if ("SEL" in fields) return null
    val key = "S.browser_fallback_url="
    val encoded = fields.singleOrNull { it.startsWith(key) }?.removePrefix(key) ?: return null
    val url = decodeIntentValue(encoded) ?: return null
    if (!url.startsWith("https://")) return null
    // ArkWeb requires an explicit path. Preserve the exact query and fragment of root links.
    val path = url.indexOfAny(charArrayOf('/', '?', '#'), startIndex = "https://".length)
    val destination = when {
        path < 0 -> "$url/"
        url[path] == '/' -> url
        else -> url.substring(0, path) + "/" + url.substring(path)
    }
    return publicCampusDestination(destination)
}
