package com.xjtu.toolbox.harmony

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.browser.browserPublicActionUrl
import com.xjtu.toolbox.browser.isBrowserAuthHop
import com.xjtu.toolbox.browser.shareableUrl
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Holds private URL state only for the current navigation owner, never in the saved stack. */
internal class PhoneBrowser(
    startUrl: String,
    private var thenUrl: String,
    private val staticLink: Boolean,
    private val epoch: Long,
    private val accountId: String?,
    private val target: com.xjtu.toolbox.plugin.PluginWebTarget? = null,
) {
    private var id = 0
    private var lastArea: String? = null
    private var mountedOnce = false
    private var generation = 0
    var bounds by mutableStateOf(Rect.Zero)
    var menuOpen by mutableStateOf(false)
    var url by mutableStateOf(startUrl)
        private set
    var title by mutableStateOf("浏览器")
        private set
    var progress by mutableStateOf<Float?>(0f)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var attempt by mutableIntStateOf(0)
        private set
    var desktop by mutableStateOf(BrowserPreferences.desktopByDefault(startUrl))
        private set
    private var darkTheme = false
    var siteDark by mutableStateOf(BrowserPreferences.enabled(startUrl))
        private set

    val canUseVpn: Boolean get() = !staticLink && BrowserPreferences.isCampusHost(browserHost(url), includeRoot = false)

    fun current() = AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == accountId

    fun registered(id: Int) {
        this.id = id
    }

    private fun area(): String = buildJsonObject {
        put("x", bounds.left)
        put("y", bounds.top)
        put("width", bounds.width)
        put("height", bounds.height)
        put("hidden", bounds.isEmpty || menuOpen || failure != null)
        put("staticLink", staticLink)
        put("domain", BrowserPreferences.CAMPUS_DOMAIN)
        put("desktopWidth", BrowserPreferences.DESKTOP_WIDTH)
        target?.let {
            put("origins", JsonArray(it.origins.map(::JsonPrimitive)))
            put("allowSubdomains", it.allowSubdomains)
        }
        put("desktop", desktop)
        put("dark", BrowserPreferences.darkChoice(url, darkTheme, siteDark) == true)
    }.toString()

    fun updateArea(darkTheme: Boolean = this.darkTheme) {
        this.darkTheme = darkTheme
        if (!current() || id == 0) return
        val area = area()
        if (lastArea == area) return
        lastArea = area
        Host.post("webBounds", id.toString(), area)
    }

    suspend fun show(lms: LmsIdentity): Boolean {
        if (!current() || bounds.isEmpty) return false
        if (mountedOnce && isBrowserAuthHop(url)) {
            failure = "请从原入口重新打开需要验证的网页"
            progress = null
            return false
        }
        val owner = ++generation
        siteDark = BrowserPreferences.enabled(url)
        progress = 0f
        failure = null
        if (target == null) lms.beginWeb()
        return try {
            val firstArea = area()
            lastArea = firstArea
            Host.call("web", url, firstArea, browser = this)
            generation == owner
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: HostError) {
            if (generation == owner && current()) failure = "无法打开网页，请重试"
            false
        } finally {
            if (generation == owner) {
                id = 0
                menuOpen = false
                lastArea = null
            }
            if (target == null) lms.endWeb()
        }
    }

    fun event(requestId: Int, kind: Int, value: String) {
        if (requestId != id || !current()) return
        when (kind) {
            10 -> if (value.length <= 512) title = value.ifBlank { "浏览器" }
            11 -> if (value.length <= 8192) {
                mountedOnce = true
                url = value
                siteDark = BrowserPreferences.enabled(url)
                failure = null
                progress = 0f
            }
            12 -> value.toIntOrNull()?.takeIf { it in 0..100 }?.let { if (progress != null) progress = it / 100f }
            13 -> {
                failure = if (value == "tls") "学校网站的证书验证未通过" else "网页加载失败，请重试"
                progress = null
            }
            14 -> {
                if (value != url) return
                progress = null
                if (failure == null && thenUrl.isNotBlank() && !isBrowserAuthHop(url)) {
                    val next = thenUrl
                    thenUrl = ""
                    load(next)
                }
            }
            15 -> showBriefMessage("已阻止跳转到未允许的网址")
        }
    }

    fun retry() {
        failure = null
        progress = 0f
        if (id == 0) attempt++
        else Host.post("webRefresh", id.toString())
    }

    fun load(url: String) {
        if (current() && id != 0 && url.length <= 8192) Host.post("webLoad", id.toString(), url)
    }

    fun toggleDesktop() {
        desktop = !desktop
        updateArea()
    }

    fun toggleDark() {
        BrowserPreferences.setEnabled(url, !siteDark)
        siteDark = BrowserPreferences.enabled(url)
        updateArea()
    }

    fun actionUrl(vpn: WebVpnCodec): String? = browserPublicActionUrl(shareableUrl(url, vpn))
}
