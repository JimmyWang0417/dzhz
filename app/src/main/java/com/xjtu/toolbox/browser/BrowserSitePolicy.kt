package com.xjtu.toolbox.browser

import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView
import com.xjtu.toolbox.app.l10n.AppStrings

/** 手指按下到抬起期间不让外层抢手势：地图拖动、缩放不会被页面外的滑动接走。受控站点用它。 */
internal class GestureLockedWebView(context: Context) : WebView(context) {
    private var actualVisibility = windowVisibility
    private var holding = false
    private var busy = false

    /** 仅在后台定位尚未就绪时沿用原有亮屏保护。就绪后允许系统自动熄屏。 */
    internal fun setPageBusy(value: Boolean) {
        busy = value
        keepScreenOn = busy && !holding && !disposed
    }
    // 新文档传 null，单页应用传新路由。使旧文档尚未返回的脚本立即失效。
    internal var pageChanged: ((String?) -> Unit)? = null
    private var disposed = false
    private var ownerActive: (() -> Boolean)? = null
    private var unbind: (() -> Unit)? = null

    internal val rendererVisibility: Int get() = if (holding) VISIBLE else actualVisibility

    /** 仅由已确认开跑的控制器启用。不改变 View、本地生命周期或其他网页的可见性。 */
    internal fun holdForRun(enabled: Boolean) {
        if (enabled && !checkBinding()) return
        if (holding == enabled) return
        holding = enabled
        setPageBusy(busy)
        super.onWindowVisibilityChanged(rendererVisibility)
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        actualVisibility = visibility
        val wasHolding = holding
        if (!checkBinding() && wasHolding) return // disposeBinding 已恢复实际值
        super.onWindowVisibilityChanged(rendererVisibility)
    }

    internal fun bindSite(policy: BrowserSitePolicy) {
        val bind = policy.bind ?: return
        if (disposed || ownerActive != null) return
        ownerActive = policy.active
        if (!checkBinding()) return
        val release = try {
            bind(this)
        } catch (error: Exception) {
            disposeBinding()
            throw error
        }
        // 绑定过程也可能同步关闭页面。
        if (disposed) release() else {
            unbind = release
            checkBinding()
        }
    }

    internal fun checkBinding(): Boolean {
        if (ownerActive?.invoke() == false) disposeBinding()
        return !disposed
    }

    internal fun disposeBinding() {
        if (disposed) return
        disposed = true
        setPageBusy(false)
        ownerActive = null
        pageChanged = null
        val release = unbind
        unbind = null
        // 渲染器异常时也必须释放宿主资源。
        runCatching { holdForRun(false) }
        runCatching { release?.invoke() }
    }

    override fun onDetachedFromWindow() {
        disposeBinding()
        super.onDetachedFromWindow()
    }

    override fun destroy() {
        disposeBinding()
        super.destroy()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.onTouchEvent(event)
    }
}

/**
 * 内置浏览器打开受控站点（例如实时乐跑）时的额外约定。受控页不对外转发地址或下载。
 */
class BrowserSitePolicy(
    /** 在 allowedOrigins 基础上收紧主框架导航，包含协议和端口。 */
    private val allowsNavigation: (url: String) -> Boolean,
    /** 网页申请定位时走系统授权；只对 allowedOrigins 内的页面放行。 */
    val location: Boolean = false,
    /** 网址处在进行中的会话（如正在跑步）时保持亮屏，离开要先确认。 */
    val busy: (url: String) -> Boolean = { false },
    /** [busy] 时在页面里跑的脚本：返回 `false` 才直接离开，其余一律先弹 [leaveMessage] 确认。 */
    val leaveGuard: String? = null,
    val leaveMessage: String = AppStrings.current.browserLeaveDefaultMsg,
    /** 每次加载完成或单页路由变化后注入的脚本。 */
    val pageScript: (url: String) -> String? = { null },
    /** 前提（如账号未切换）仍成立；不成立时拦下全部请求。 */
    val active: () -> Boolean = { true },
    /** 首次加载前准备（如只注入本站 cookie），关页时 [release] 撤销。 */
    val prepare: suspend () -> Unit = {},
    val release: () -> Unit = {},
    /** prepare 完成、首次加载前绑定该 WebView。返回的清理操作只执行一次。 */
    val bind: ((WebView) -> (() -> Unit))? = null,
) {
    fun permits(url: String): Boolean = active() && allowsNavigation(url)
}
