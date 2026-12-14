package com.xjtu.toolbox.browser

import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView

/** 手指按下到抬起期间不让外层抢手势：地图拖动、缩放不会被页面外的滑动接走。受控站点用它。 */
internal class GestureLockedWebView(context: Context) : WebView(context) {
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.onTouchEvent(event)
    }
}

/**
 * 内置浏览器打开受控站点（例如实时乐跑）时的额外约定。站点范围仍由 [BrowserScreen] 的 allowedOrigins 管。
 */
class BrowserSitePolicy(
    /** 网页申请定位时走系统授权；只对 allowedOrigins 内的页面放行。 */
    val location: Boolean = false,
    /** 网址处在进行中的会话（如正在跑步）时保持亮屏，离开要先确认。 */
    val busy: (url: String) -> Boolean = { false },
    /** [busy] 时在页面里跑的脚本：返回 `false` 才直接离开，其余一律先弹 [leaveMessage] 确认。 */
    val leaveGuard: String? = null,
    val leaveMessage: String = "离开后网页里进行中的操作可能中断。",
    /** 每次加载完成或单页路由变化后注入的脚本。 */
    val pageScript: (url: String) -> String? = { null },
    /** 前提（如账号未切换）仍成立；不成立时拦下全部请求。 */
    val active: () -> Boolean = { true },
    /** 首次加载前准备（如只注入本站 cookie），关页时 [release] 撤销。 */
    val prepare: suspend () -> Unit = {},
    val release: () -> Unit = {},
)
