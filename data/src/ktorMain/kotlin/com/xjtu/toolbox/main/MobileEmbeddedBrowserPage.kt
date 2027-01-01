package com.xjtu.toolbox.main

import androidx.compose.ui.geometry.Rect
import com.xjtu.toolbox.webvpn.WebVpnCodec

/** 内嵌浏览器页面契约（由宿主平台视图实现）。 */
interface MobileEmbeddedBrowserPage {
    val url: String
    val title: String
    val progress: Float?
    val desktop: Boolean
    val siteDark: Boolean
    val canUseVpn: Boolean
    val publicEntry: String?
    val parent: MobileEmbeddedBrowserPage? get() = null
    val hasParent: Boolean get() = parent != null
    var menuOpen: Boolean
    val failure: String?
    var bounds: Rect
    val attempt: Int
    val requestedLink: String?
    val actionLocation: String

    fun current(): Boolean
    suspend fun show(): Boolean
    fun takeLink(): String?
    fun updateArea(darkTheme: Boolean)
    fun actionUrl(vpn: WebVpnCodec): String?
    fun shareTitle(url: String): String
    fun retry()
    fun load(url: String) {}
    fun toggleDesktop()
    fun toggleDark()
}
