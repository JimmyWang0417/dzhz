package com.xjtu.toolbox.nav

import android.view.View
import top.yukonga.miuix.kmp.nav.core.NavBackStack

fun androidNavigator(backStack: NavBackStack, hostView: View): AppNavigator {
    /**
     * 出栈前拿走内嵌 View（WebView 等）的焦点。它带着焦点被移除时，Android 会在 Compose 应用变更的途中
     * 同步重分配焦点，焦点搜索去组合首页 Pager 里尚未应用的页，抛 "pending composition has not been applied"。
     * 顺带设成不可聚焦，免得重分配时又落回还在退场动画里的它。
     */
    fun dropEmbeddedFocus() {
        val root = hostView
        val focused = root.findFocus() ?: return
        if (focused === root) return
        focused.isFocusable = false
        focused.clearFocus()
    }
    return AppNavigator(backStack, ::dropEmbeddedFocus)
}
