package com.xjtu.toolbox.browser

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings
import io.ktor.http.Url

/** A navigation must never pair the preceding page's title with the new destination. */
class BrowserDocument(initialUrl: String) {
    var url by mutableStateOf(initialUrl)
        private set
    // History is only for checking gestures and toolbar actions. Never use it to load a page or install credentials.
    var actionLocation by mutableStateOf(initialUrl)
        private set
    private var receivedTitle by mutableStateOf("")
    val title: String get() = receivedTitle.ifBlank { WebVpnStrings.current.browserTitle }

    fun navigate(destination: String) {
        if (destination.substringBefore('#') != actionLocation.substringBefore('#')) receivedTitle = ""
        url = destination
        actionLocation = destination
    }

    fun history(destination: String) {
        if (destination == actionLocation || destination.length !in 1..8192 ||
            destination.any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return
        val sameOrigin = runCatching {
            val from = Url(url)
            val to = Url(destination)
            to.user == null && to.password == null && to.protocol == from.protocol &&
                to.host.equals(from.host, ignoreCase = true) && to.port == from.port &&
                destination.startsWith(to.protocol.name + "://", ignoreCase = true)
        }.getOrDefault(false)
        if (!sameOrigin) return
        if (destination.substringBefore('#') != actionLocation.substringBefore('#')) receivedTitle = ""
        actionLocation = destination
    }

    /** A same-origin history change may not turn an authentication page into a public gesture source. */
    fun acceptsGestureFrom(page: String): Boolean =
        page == actionLocation && browserPublicActionUrl(url) != null && browserPublicActionUrl(page) != null

    fun receiveTitle(value: String?) {
        receivedTitle = value.orEmpty().trim()
    }

    /** Either WebView can report the raw gateway URL as the title until the document sets one. */
    fun shareTitle(publicUrl: String): String =
        receivedTitle.takeUnless {
            it == WebVpnStrings.of(ResolvedLanguage.ZH_CN).browserTitle ||
                it == WebVpnStrings.of(ResolvedLanguage.EN).browserTitle ||
                it == url || it == publicUrl ||
                it.startsWith("https://", true) || it.startsWith("http://", true)
        }.orEmpty()
}
