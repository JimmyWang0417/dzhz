package com.xjtu.toolbox.util

import android.content.Context
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewOutcomeReceiver
import androidx.webkit.WebViewStartUpConfig
import androidx.webkit.WebViewStartUpResult
import androidx.webkit.WebViewStartupException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import java.util.concurrent.Executor

/**
 * 提前跑网页内核启动里能放后台的那部分。必须在主线程跑的留给第一次真正打开网页时，不在这里抢界面。
 * 只是提前准备，失败了（没装或正在更新系统 WebView）就当没做过。
 */
fun warmUpWebViewEngine(context: Context) {
    // 没装或停用了系统 WebView 时，异常是在后台线程里直接抛的，不走 onError；不在这里接住会让整个 App 闪退
    val background = Executor { task ->
        Dispatchers.IO.asExecutor().execute {
            runCatching { task.run() }.onFailure { Log.w("WebViews", "engine warm-up failed: ${it.message}") }
        }
    }
    runCatching {
        val config = WebViewStartUpConfig.Builder(background)
            .setShouldRunUiThreadStartUpTasks(false)
            .build()
        WebViewCompat.startUpWebView(
            context, config,
            object : WebViewOutcomeReceiver<WebViewStartUpResult, WebViewStartupException> {
                override fun onResult(result: WebViewStartUpResult) = Unit
                override fun onError(error: WebViewStartupException) {
                    Log.w("WebViews", "engine warm-up failed: ${error.message}")
                }
            },
        )
    }.onFailure { Log.w("WebViews", "engine warm-up failed: ${it.message}") }
}

/**
 * 释放一个不再使用的 WebView。给 Compose `AndroidView(onRelease = …)` 用。
 *
 * AndroidView 离开组合时只把 View 从树上摘掉，不会调 [WebView.destroy]；WebView 持有
 * Chromium 渲染进程句柄、JS 上下文等原生资源，不销毁的话每进出一次页面就泄漏一份。
 *
 * 顺序照官方建议：先停加载、断开回调和 JS 接口，从父布局移除，最后 destroy。
 * 每一步都兜住异常——释放失败不能反过来让退出页面崩溃。
 */
fun WebView.releaseSafely(jsInterfaceNames: Collection<String> = emptyList()) {
    runCatching { stopLoading() }
    runCatching { setDownloadListener(null) }
    runCatching { webChromeClient = null }
    jsInterfaceNames.forEach { name -> runCatching { removeJavascriptInterface(name) } }
    runCatching { (parent as? ViewGroup)?.removeView(this) }
    runCatching { removeAllViews() }
    runCatching { destroy() }
}

/**
 * 渲染进程崩了或被系统回收内存时调用，供 `WebViewClient.onRenderProcessGone` 直接返回。
 *
 * 不接这个回调（默认返回 false）系统会把整个 App 一起杀掉；卓易通这类内存紧的安卓容器里，
 * WebOffice 这种重页面就是这样闪退的。死掉的 WebView 不能复用，照官方建议释放掉再交给 [onGone] 换界面。
 */
fun WebView.recoverFromRendererGone(onGone: () -> Unit): Boolean {
    releaseSafely()
    onGone()
    return true
}
