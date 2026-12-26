package com.xjtu.toolbox.ios

import com.xjtu.toolbox.browser.BrowserDocument

/** WebKit 的通知可能晚于用户操作。只接受当前已提交文档的同源地址，拒绝时不能回退到旧地址。 */
internal fun BrowserDocument.actionPage(current: String?, committed: Boolean): String? {
    if (!committed || current.isNullOrEmpty()) return null
    history(current)
    return current.takeIf { it == actionLocation }
}

/** 电话与 intent 回退只接受主框架的直接点击，提交地址和当前地址都必须能公开。 */
internal fun BrowserDocument.gesturePage(current: String?, tapped: Boolean, mainFrame: Boolean): String? =
    current?.takeIf { tapped && mainFrame && acceptsGestureFrom(it) }
