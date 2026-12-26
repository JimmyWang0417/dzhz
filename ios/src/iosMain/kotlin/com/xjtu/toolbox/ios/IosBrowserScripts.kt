package com.xjtu.toolbox.ios

import com.xjtu.toolbox.browser.BROWSER_BACK_HOOK
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.settings.SettingsStore
import platform.Foundation.NSBundle
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile

/** 注进网页的脚本，与安卓内置浏览器同一套。 */
internal object IosBrowserScripts {
    const val BACK_HANDLER = "xtbBack"

    /** 网页自己的「返回」交给 App：单页应用里前面没有历史时，系统什么都不做，用户会卡在那一页。 */
    val back: String =
        "$BROWSER_BACK_HOOK({back:function(n){window.webkit.messageHandlers.$BACK_HANDLER.postMessage(String(n));}});"

    /** `target=_blank` 的 POST 表单改在本页提交：新窗口拿不到表单内容，打开是空的。 */
    const val POST_FORM = """(function(){if(window.__xtbForm)return;window.__xtbForm=true;
var P=HTMLFormElement.prototype,send=P.submit;
function framed(w,t){for(var i=0;i<w.length;i++){try{if(w[i].name===t||framed(w[i],t))return true;}catch(e){}}return false;}
function known(t){return framed(window.top,t)||Array.prototype.some.call(document.querySelectorAll('iframe,frame'),function(e){return e.name===t;});}
function here(f,b){var m=b&&b.getAttribute('formmethod')||f.getAttribute('method')||'';
var own=b&&b.getAttribute('formtarget'),t=(own||f.getAttribute('target')||'').trim();
if(m.toLowerCase()!=='post'||!t||/^_(self|parent|top)$/i.test(t)||t.toLowerCase()!=='_blank'&&known(t))return function(){};
var e=own?b:f,k=own?'formtarget':'target',v=e.getAttribute(k);e.setAttribute(k,'_self');
return function(){if(v===null)e.removeAttribute(k);else e.setAttribute(k,v);};}
P.submit=function(){var back=here(this);try{return send.call(this);}finally{back();}};
document.addEventListener('submit',function(e){if(e.target instanceof HTMLFormElement)setTimeout(here(e.target,e.submitter),0);},true);})()"""

    /** 桌面版只改页面宽度、不换 UA：统一认证的登录态绑定 UA。 */
    const val DESKTOP = """(function(){var m=document.querySelector('meta[name=viewport]');
if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}
m.content='width=${BrowserPreferences.DESKTOP_WIDTH}';})()"""

    /** 网页变暗用的 Dark Reader，随安装包带。没带进来时不提供深色。 */
    private val darkReader: String? by lazy {
        NSBundle.mainBundle.resourcePath?.let {
            NSString.stringWithContentsOfFile("$it/darkreader.min.js", NSUTF8StringEncoding, null)
        }
    }

    val darkAvailable: Boolean get() = darkReader != null

    private const val ENABLE = "DarkReader.setFetchMethod(window.fetch);" +
        "DarkReader.enable({brightness:100,contrast:100,sepia:0,mode:1});"

    /** 网页一开始就变暗，不先白一下。每个网站要不要变暗写进脚本里按当前网址判断。 */
    fun darkEarly(): String? {
        val library = darkReader ?: return null
        fun hosts(enabled: Boolean) = BrowserPreferences.overrides(enabled)
            .joinToString(",", "[", "]") { "\"${it.replace("\"", "").replace("\\", "")}\"" }
        return """(function(){try{
var h=(location.hostname||'').toLowerCase(),u=(location.href||'').toLowerCase();
if(!h||u==='about:blank')return;
if(['login.xjtu.edu.cn','cas.xjtu.edu.cn','identity1.xjtu.edu.cn','org.xjtu.edu.cn'].indexOf(h)>=0)return;
if(u.indexOf('captcha')>=0||u.indexOf('geetest')>=0)return;
var on=${hosts(true)},off=${hosts(false)};
if(!(on.indexOf(h)>=0||(off.indexOf(h)<0&&${SettingsStore().browserFollowDark})))return;
if(!window.DarkReader){$library
}
$ENABLE
}catch(e){}})();"""
    }

    /** 已经打开的网页切换深浅。 */
    fun dark(enabled: Boolean): String? {
        if (!enabled) return "(function(){try{if(window.DarkReader)DarkReader.disable();}catch(e){}})();"
        val library = darkReader ?: return null
        return "(function(){try{if(!window.DarkReader){$library\n}\n$ENABLE}catch(e){}})();"
    }
}
