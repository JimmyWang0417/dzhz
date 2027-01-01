package com.xjtu.toolbox.harmony

/**
 * Strict validator for launching external system browsers on HarmonyOS (#1123, #1205).
 * Only http/https URLs with a valid host and optional port (1..65535) are allowed;
 * javascript:, file:, ohos:, data:, userinfo credentials, whitespace, backslashes,
 * and control characters are rejected.
 */
internal object ExternalBrowserUrl {
    const val MAX_LENGTH = 8192

    private val pattern = Regex(
        """^https?://([a-z0-9](?:[a-z0-9-]*[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]*[a-z0-9])?)*)(?::([1-9][0-9]{0,4}))?(?:[/?#].*)?$""",
        RegexOption.IGNORE_CASE,
    )

    fun isAllowed(raw: String): Boolean {
        if (raw.isEmpty() || raw.length > MAX_LENGTH) return false
        if (raw.any { it.isWhitespace() || it == '\\' || it.code < 0x20 || it.code == 0x7f }) return false
        val match = pattern.matchEntire(raw) ?: return false
        val port = match.groupValues[2]
        if (port.isNotEmpty()) {
            val number = port.toIntOrNull() ?: return false
            if (number !in 1..65535) return false
        }
        return true
    }
}
