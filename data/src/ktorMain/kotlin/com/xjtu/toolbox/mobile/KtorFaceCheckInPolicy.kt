package com.xjtu.toolbox.mobile

/**
 * Pure origin, navigation, camera-permission, and JS-injection policy for isolated FaceCheckIn WebViews.
 *
 * Security invariants:
 * - Only HTTPS URLs on default port (implicit or explicit `:443`) with no userinfo, backslashes,
 *   whitespace, control characters, percent-encoding, or `.`/`..` path segments are accepted.
 * - Main-frame navigation is restricted to `bk-kq.xjtu.edu.cn` student/CAS paths and XJTU CAS hosts.
 * - Camera permission (`onPermissionRequest`) is restricted to `https://bk-kq.xjtu.edu.cn` on a
 *   committed student page (`/studenth5/student/...`) in the foreground for the active account.
 * - `face-navigation.js` injection is forbidden on login/CAS pages and redirect origins.
 */
internal object KtorFaceCheckInPolicy {
    const val ORIGIN = "https://bk-kq.xjtu.edu.cn"
    const val HOST = "bk-kq.xjtu.edu.cn"
    val LOGIN_HOSTS: Set<String> = setOf("login.xjtu.edu.cn", "cas.xjtu.edu.cn")
    val navigationOrigins: List<String> = listOf(ORIGIN) + LOGIN_HOSTS.map { "https://$it" }

    private val HOST_PATTERN = Regex("^[a-z0-9-]+(?:\\.[a-z0-9-]+)+$")
    private const val MAX_URL_LENGTH = 8192

    private fun secureTarget(url: String?): Pair<String, String>? {
        if (url == null || url.isEmpty() || url.length > MAX_URL_LENGTH) return null
        if (url.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return null
        if (!url.startsWith("https://", ignoreCase = true)) return null
        val rest = url.substring(8).substringBefore('?').substringBefore('#')
        val authority = rest.substringBefore('/')
        if (authority.isEmpty() || '@' in authority) return null
        val host = authority.lowercase().removeSuffix(":443")
        if (':' in host || !HOST_PATTERN.matches(host)) return null
        val rawPath = "/" + rest.substringAfter('/', "")
        if ('%' in rawPath || '\\' in rawPath) return null
        if (rawPath.split('/').any { it == "." || it == ".." }) return null
        return host to rawPath
    }

    fun isNavigationAllowed(url: String?): Boolean {
        val (host, path) = secureTarget(url) ?: return false
        return when (host) {
            HOST -> path == "/student-h5" || path == "/studenth5" ||
                path.startsWith("/studenth5/") || path.startsWith("/sa/auth/cas/")
            in LOGIN_HOSTS -> true
            else -> false
        }
    }

    fun isLoginPage(url: String?): Boolean {
        val (host, path) = secureTarget(url) ?: return false
        return host in LOGIN_HOSTS ||
            (host == HOST && (path.startsWith("/sa/auth/cas/") || path.startsWith("/studenth5/login")))
    }

    fun isStudentPage(url: String?): Boolean {
        val (host, path) = secureTarget(url) ?: return false
        return host == HOST && path.startsWith("/studenth5/student/")
    }

    fun isExactFaceOrigin(origin: String?): Boolean {
        if (origin == null || origin.isEmpty() || origin.length > MAX_URL_LENGTH) return false
        if (origin.any { it.isWhitespace() || it.isISOControl() || it == '\\' || it == '?' || it == '#' }) return false
        val (host, path) = secureTarget(origin) ?: return false
        return host == HOST && (path == "/" || path.isEmpty())
    }

    fun canRequestCamera(
        origin: String?,
        pageUrl: String?,
        foreground: Boolean,
        current: Boolean,
        committed: Boolean,
        hasFailure: Boolean,
    ): Boolean = foreground && current && committed && !hasFailure &&
        isExactFaceOrigin(origin) && !isLoginPage(pageUrl) && isStudentPage(pageUrl)

    fun canInjectFaceScript(
        pageUrl: String?,
        foreground: Boolean,
        current: Boolean,
        committed: Boolean,
        hasFailure: Boolean,
    ): Boolean = foreground && current && committed && !hasFailure &&
        !isLoginPage(pageUrl) && isStudentPage(pageUrl)
}
