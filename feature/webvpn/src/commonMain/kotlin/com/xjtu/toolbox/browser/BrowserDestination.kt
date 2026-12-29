package com.xjtu.toolbox.browser

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.VenueBrowserLinks
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings
import io.ktor.http.Url

/** Choose one backend for the whole navigation, including the optional post-login destination. */
class BrowserDestination(private val initial: String, private val then: String) {
    val initialHost = browserHost(initial).ifEmpty { null }
    val destinationHost = browserHost(then).ifEmpty { null }
    val site = when (destinationHost ?: initialHost) {
        "ss.xjtu.edu.cn" -> LoginType.SS
        "qms.xjtu.edu.cn" -> LoginType.QMS
        "dzpz.xjtu.edu.cn" -> LoginType.DZPZ
        "tyxylp.xjtu.edu.cn" -> LoginType.FITNESS
        "rg.lib.xjtu.edu.cn" -> LoginType.LIBRARY
        "jwapp.xjtu.edu.cn" -> LoginType.JWAPP
        "ywtb.xjtu.edu.cn", "workflow.xjtu.edu.cn" -> LoginType.YWTB
        "ncard.xjtu.edu.cn" -> LoginType.CAMPUS_CARD
        "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn" -> LoginType.ATTENDANCE
        "iclassface.xjtu.edu.cn" -> LoginType.ICLASSFACE
        "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn" -> LoginType.LMS
        "202.117.17.144" -> LoginType.VENUE
        else -> LoginType.JWXT
    }

    companion object {
        val CONVERSION_ERROR: String get() = WebVpnStrings.current.conversionError
    }

    // URLs can contain tickets. Keep them out of a generated data class toString().
    class Targets(val url: String, val then: String, private val landing: String? = null) {
        fun canContinue(finishedUrl: String): Boolean =
            then.isNotBlank() && if (landing != null) finishedUrl == landing else !isBrowserAuthHop(finishedUrl)
    }

    fun resolve(viaGateway: Boolean, vpn: WebVpnCodec): Targets {
        if (initial == VenueBrowserLinks.LOGIN && then.isNotEmpty()) {
            if (!VenueBrowserLinks.isOrder(initial, then)) return Targets("", "")
            fun target(raw: String): String {
                if (!viaGateway) return raw
                val wrapped = vpn.toVpnUrl(raw)
                require(wrapped.startsWith("https://webvpn.xjtu.edu.cn/") && vpn.fromVpnUrl(wrapped) == raw)
                return wrapped
            }
            return Targets(target(initial), target(then), target(VenueBrowserLinks.HOME))
        }
        if (!viaGateway) return Targets(initial, then)
        return Targets(
            campusBrowserTarget(initial, vpn, includeRoot = false),
            campusBrowserTarget(then, vpn, includeRoot = false),
        )
    }
}

/** Only wrap school URLs. Never put a second gateway prefix on an existing gateway link. */
fun campusBrowserTarget(raw: String, vpn: WebVpnCodec, includeRoot: Boolean = true): String {
    val host = browserHost(raw)
    if (!BrowserPreferences.isCampusHost(host, includeRoot) || host == "webvpn.xjtu.edu.cn") return raw
    val url = runCatching { Url(raw) }.getOrNull() ?: return raw
    if (url.user != null || url.password != null || raw.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return raw
    if (url.port !in 1..65535) return raw
    return vpn.toVpnUrl(raw)
}
