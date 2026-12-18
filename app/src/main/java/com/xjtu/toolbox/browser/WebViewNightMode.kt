package com.xjtu.toolbox.browser

import android.graphics.Color
import android.webkit.WebView

/**
 * 内置 WebView 的夜间模式：注入本地 Dark Reader（4.9.128），跟随 App 主题热切换。
 *
 * 不用运行时拉 jsDelivr：校园网 / WebVPN / 无网都不可靠，也多一次外联。
 * 不用 [DarkReader.auto]：它跟系统 `prefers-color-scheme`，跟不上设置里「始终浅色 / 始终深色」。
 */
object WebViewNightMode {

    private const val ASSET = "darkreader.min.js"

    @Volatile
    private var libraryJs: String? = null

    private const val ENABLE_JS = """
        (function(){
          try {
            if (!window.DarkReader) return;
            DarkReader.setFetchMethod(window.fetch);
            DarkReader.enable({brightness:100,contrast:100,sepia:0,mode:1});
          } catch (e) {}
        })();
    """

    private const val DISABLE_JS = """
        (function(){
          try {
            if (window.DarkReader) DarkReader.disable();
          } catch (e) {}
        })();
    """

    private const val HAS_JS =
        "(function(){return !!(window.DarkReader && window.DarkReader.enable);})()"

    fun enabledFor(url: String?): Boolean = BrowserPreferences.enabled(url)

    fun setEnabledFor(url: String?, enabled: Boolean) = BrowserPreferences.setEnabled(url, enabled)

    private val earlyScripts = java.util.WeakHashMap<WebView, androidx.webkit.ScriptHandler>()

    /**
     * 页面一开始就变暗（#953）：把 Dark Reader 登记成「文档开始脚本」，在网页自己的内容画出来之前启用，
     * 不再等 onPageFinished 才注入、先白一下。要不要变暗（总开关、各网站的选择、登录 / 验证码页例外）
     * 写进脚本里按当前网址判断；App 深浅或网站选择一变就重新登记。不支持的 WebView 什么都不做，
     * 仍走 [apply] 的加载完再注入，并由 [prepare] 先把底色铺成深色。
     */
    fun installEarly(view: WebView, dark: Boolean) {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)) return
        earlyScripts.remove(view)?.remove()
        if (!dark) return
        val follow = com.xjtu.toolbox.settings.SettingsStore().browserFollowDark
        fun list(enabled: Boolean) = com.xjtu.toolbox.util.AppJson.encodeToString(BrowserPreferences.overrides(enabled))
        val js = """
            (function(){
              try {
                var h = (location.hostname || '').toLowerCase();
                var u = (location.href || '').toLowerCase();
                if (!h || u === 'about:blank') return;
                if (['login.xjtu.edu.cn','cas.xjtu.edu.cn','identity1.xjtu.edu.cn','org.xjtu.edu.cn'].indexOf(h) >= 0) return;
                if (u.indexOf('captcha') >= 0 || u.indexOf('geetest') >= 0) return;
                var on = ${list(true)}, off = ${list(false)};
                var want = on.indexOf(h) >= 0 ? true : off.indexOf(h) >= 0 ? false : $follow;
                if (!want) return;
                if (!window.DarkReader) {
                  ${library(view)}
                }
                DarkReader.setFetchMethod(window.fetch);
                DarkReader.enable({brightness:100,contrast:100,sepia:0,mode:1});
              } catch (e) {}
            })();
        """.trimIndent()
        earlyScripts[view] = androidx.webkit.WebViewCompat.addDocumentStartJavaScript(view, js, setOf("*"))
    }

    /** 页面开始加载时先把 WebView 底色铺好：要变暗的网页不先露一下白底。 */
    fun prepare(view: WebView, url: String?, dark: Boolean) {
        val want = dark && enabledFor(url) && !shouldSkip(url)
        view.setBackgroundColor(if (want) Color.parseColor("#181A1B") else Color.WHITE)
    }

    /** [dark] 是 App 此刻是否深色；真正变不变暗还要看网站选择与登录页例外。 */
    fun apply(view: WebView, dark: Boolean) {
        val want = dark && enabledFor(view.url) && !shouldSkip(view.url)
        view.setBackgroundColor(if (want) Color.parseColor("#181A1B") else Color.WHITE)
        val toggle = if (want) ENABLE_JS else DISABLE_JS
        view.evaluateJavascript(HAS_JS) { loaded ->
            if (loaded == "true") {
                view.evaluateJavascript(toggle, null)
            } else if (want) {
                view.evaluateJavascript(library(view)) {
                    view.evaluateJavascript(ENABLE_JS, null)
                }
            }
        }
    }

    private fun library(view: WebView): String {
        libraryJs?.let { return it }
        val text = view.context.assets.open(ASSET).bufferedReader().use { it.readText() }
        libraryJs = text
        return text
    }

    fun shouldSkip(url: String?): Boolean = BrowserPreferences.shouldSkip(url)
}
