@file:OptIn(ExperimentalLayoutApi::class)

package com.xjtu.toolbox.browser


import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.util.recoverFromRendererGone
import com.xjtu.toolbox.util.releaseSafely
import com.xjtu.toolbox.util.WebViewAccountStorage
import com.xjtu.toolbox.webvpn.WebVpnUtil
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import com.xjtu.toolbox.ui.components.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import android.view.ViewGroup
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VpnKey
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.overlay.OverlayBottomSheet
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.zyxf.AndroidZyxfSaver
import com.xjtu.toolbox.zyxf.ZyxfDownloader
import com.xjtu.toolbox.zyxf.isCmsOneShotDownload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.URI

private const val TAG = "BrowserScreen"

/** 学校链接首载前最多等统一认证补新多久（#1056）；超时先加载，补新跑完后再注一遍新 cookie。 */
private const val SSO_WAIT_MS = 8_000L

/**
 * 将 OkHttp CookieJar 中的 cookies 同步到 Android WebView CookieManager
 * 兼容 PersistentCookieJar 和 java.net.CookieManager
 */
/** Set-Cookie 的 Expires 要求 RFC 1123 GMT 格式。 */
private fun httpDate(epochMillis: Long): String =
    java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
        .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }
        .format(java.util.Date(epochMillis))

/**
 * 把 OkHttp cookie 序列化成 [android.webkit.CookieManager] 的 Set-Cookie 值（#631）。
 *
 * 属性语义（CodeRabbit 六轮 #5632 / 七轮核）：
 * - host-only cookie（无 Domain 属性获取而来）**不带** Domain——统一注入 Domain 会把
 *   它扩到子域；不带时 WebView 按注入 URL 的 host 记为仅该主机可见；
 * - 域 cookie 保留 Domain，按其原本的作用范围（含子域）发送；
 * - Path / Expires / Secure / HttpOnly 全保留，丢失会话 cookie 或被脚本读取都是漏洞。
 */
internal fun serializeCookieForWebView(cookie: okhttp3.Cookie): String = buildString {
    append("${cookie.name}=${cookie.value}")
    if (!cookie.hostOnly) append("; Domain=${cookie.domain}")
    append("; Path=${cookie.path}")
    // 带上到期时间，否则注进 WebView 会退化成会话 cookie，进程一死就没了
    if (cookie.persistent) {
        append("; Expires=${httpDate(cookie.expiresAt)}")
    }
    if (cookie.secure) append("; Secure")
    // 保留 HttpOnly：丢了它页面脚本就能用 document.cookie 读到会话值（CodeRabbit #631）
    if (cookie.httpOnly) append("; HttpOnly")
}

/**
 * 统一认证（login / cas）主机上的 cookie 只给 WebView 带 TGC，别的（主要是它的流程会话 `SESSION`）不带。
 *
 * 统一认证在流程会话里记着「这条登录流程登完跳回哪个站」。WebView 和 App 拿着同一个会话号时，两边同时
 * 走免密跳转（比如网页里点服务、首页后台刷新）会互相覆盖：停在登录页，或者跳回别的站（实测：并发时教务、
 * 校园卡、移动教务都出现过）。只带 TGC 时统一认证会给 WebView 另发一个它自己的会话，免密照常（实测：
 * 开放平台入口与一网通办都能直接进，5 轮并发 15/15 不串线）。
 *
 * 按 cookie 自己的域判断：挂在 `xjtu.edu.cn` 整个域上的 cookie 不受影响。
 */
internal fun keepOutOfWebView(cookie: okhttp3.Cookie): Boolean =
    (cookie.domain == "login.xjtu.edu.cn" || cookie.domain == "cas.xjtu.edu.cn") && cookie.name != "TGC"

/** 把 [cookie] 从 WebView 里删掉的 Set-Cookie：同名、同 Domain/Path、立即过期。 */
internal fun expireCookieForWebView(cookie: okhttp3.Cookie): String = buildString {
    append("${cookie.name}=")
    if (!cookie.hostOnly) append("; Domain=${cookie.domain}")
    append("; Path=${cookie.path}")
    append("; Max-Age=0")
    if (cookie.secure) append("; Secure")
}

/**
 * 把 App 会话里的 cookie 注进 WebView。
 *
 * [restrictToSchool]（#1056）：普通内置浏览器（含系统「默认打开」交进来的学校链接）只允许注入学校域名
 * 白名单与场馆 IP 的 cookie——自动登录绝不能被任意 URL 触发；插件页声明的关联站点、受控站点有自己的
 * 白名单与会话流程，传 false 保持原样。
 */
internal fun syncCookiesToWebView(
    site: SiteSession?,
    extraDomains: List<String> = emptyList(),
    restrictToSchool: Boolean = false,
) {
    syncCookiesToWebView(site?.client, extraDomains, restrictToSchool)
}

internal fun syncCookiesToWebView(
    client: OkHttpClient?,
    extraDomains: List<String> = emptyList(),
    restrictToSchool: Boolean = false,
) {
    if (client == null) return
    val webCookieManager = android.webkit.CookieManager.getInstance()
    webCookieManager.setAcceptCookie(true)

    try {
        val jar = client.cookieJar
        if (jar is com.xjtu.toolbox.network.PersistentCookieJar) {
            // 使用 PersistentCookieJar：向常见域名查询 cookies（固定清单全是 xjtu.edu.cn 下的学校域名）
            val fixed = listOf(
                "login.xjtu.edu.cn", "cas.xjtu.edu.cn", "org.xjtu.edu.cn",
                "jwxt.xjtu.edu.cn", "ywtb.xjtu.edu.cn",
                // 考勤：门户 kq，本科业务 bk-kq，研究生业务 yjs-kq
                "kq.xjtu.edu.cn", "bk-kq.xjtu.edu.cn", "yjs-kq.xjtu.edu.cn",
                "ncard.xjtu.edu.cn", "rg.lib.xjtu.edu.cn", "jwapp.xjtu.edu.cn",
                "lg.xjtu.edu.cn", "lms-new.xjtu.edu.cn", "lms-h5.xjtu.edu.cn", "webvpn.xjtu.edu.cn",
                // 学堂（含 h5 作业提交页）的统一认证经 identity1 中转，它自己的 SSO 会话 cookie 也要带上
                "identity1.xjtu.edu.cn",
            )
            val domains = (fixed + browserCookieDomains(extraDomains, restrictToSchool)).distinct()
            var count = 0
            for (domain in domains) {
                // 用 loadAllForHost 而不是 loadForRequest：后者会按请求路径过滤，而这里只能
                // 构造一个路径为 "/" 的 URL，结果是所有 Path 更深的 cookie（WebVPN 网关大量
                // 使用）被静默丢弃——注入看着成功，实际残缺。详见 PersistentCookieJar 里的说明。
                val cookies = jar.loadAllForHost(domain)
                for (cookie in cookies) {
                    if (keepOutOfWebView(cookie)) {
                        // 以前版本注进去的副本也删掉，否则 WebView 仍拿着和 App 同一个会话号
                        val expired = expireCookieForWebView(cookie)
                        webCookieManager.setCookie("https://$domain/", expired)
                        if (!cookie.secure) webCookieManager.setCookie("http://$domain/", expired)
                        continue
                    }
                    val cookieStr = serializeCookieForWebView(cookie)
                    webCookieManager.setCookie("https://$domain/", cookieStr)
                    if (!cookie.secure) webCookieManager.setCookie("http://$domain/", cookieStr)
                    count++
                }
            }
            webCookieManager.flush()
            Log.d(TAG, "Cookie sync complete, total: $count")
        } else {
            Log.d(TAG, "Cookie sync skipped: unsupported jar ${jar.javaClass.name}")
        }
    } catch (e: Exception) {
        Log.e(TAG, "Cookie sync failed", e)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BrowserScreen(
    initialUrl: String = "",
    thenUrl: String = "",
    site: SiteSession? = null,
    cookieClient: OkHttpClient? = null,
    /** 额外的 cookie 仓库（不同访问方式各一份）；与 [cookieClient] 一起逐个同步，按仓库去重。 */
    extraCookieClients: List<OkHttpClient> = emptyList(),
    extraCookieDomains: List<String> = emptyList(),
    /**
     * cookie client 收集时的账号代数（CodeRabbit 三轮）：屏障校验用这个代数而不是浏览器
     * 启动时现取的——收集之后、屏障之前切了账号的话，旧账号的 cookie 绝不能注进
     * 新账号刚清理完的共享存储。null = 没有外部 cookie 仓库，按启动时代数校验（既有行为）。
     */
    expectedAccountEpoch: Long? = null,
    /**
     * 从「网站导航」（xjtu-links.com）这类校外目录进页时，先把统一认证的登录态补新（#1020）：
     * 目录里点开的多是校内服务，注进 WebView 的 TGC 得是活的才能经 CAS 免密进入；补新完再把
     * 新 cookie 注一遍。补不上（没网、取消短信验证、未登录）也照常加载，网页里还能自己登录。
     * null = 不补新（插件页、受控站点等入口行为不变）。
     */
    prepareWebSso: (suspend () -> Unit)? = null,
    /**
     * 首载前先等 [prepareWebSso] 补新跑完（#1056 学校链接）：系统「默认打开」或粘贴进来的学校网址，
     * 首载就是校内页面，TGC 过期时直接加载会落到统一认证登录页。最多等 [SSO_WAIT_MS]，补不上
     * （没网、取消短信验证、未登录）也照常加载；等不及的补新继续在后台跑，跑完会把新 cookie 再注一遍。
     * 默认 false = 行为不变。
     */
    awaitWebSsoBeforeLoad: Boolean = false,
    /** 地址还没备好（[initialUrl] 为空）：先出空白页和进度条，等 [initialUrl] 有值再加载。 */
    waiting: Boolean = false,
    /** 只允许停留的站点（scheme + host）；空 = 不限制。只查主框架导航，子资源不管。 */
    allowedOrigins: List<String> = emptyList(),
    /** [allowedOrigins] 是否连子域名一起放行。 */
    allowSubdomains: Boolean = false,
    /** 「更多」里的「问小岱」。 */
    onAskAgent: ((com.xjtu.toolbox.agent.AgentForward) -> Unit)? = null,
    /** 受控站点的定位、离开确认、注入脚本等约定。 */
    policy: BrowserSitePolicy? = null,
    demoProfile: Boolean = false,
    onBack: () -> Unit
) {
    var currentUrl by remember { mutableStateOf(initialUrl) }
    var isLoading by remember { mutableStateOf(waiting || awaitWebSsoBeforeLoad) }
    var pageTitle by remember { mutableStateOf("浏览器") }
    var progress by remember { mutableFloatStateOf(if (waiting || awaitWebSsoBeforeLoad) 10f else 0f) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    if (policy?.bind != null) SideEffect {
        (webViewRef as? GestureLockedWebView)?.checkBinding()
    }
    var menuOpen by remember { mutableStateOf(false) }
    // 「在外部浏览器打开」遇到多个外部浏览器时弹出的应用内选择单（#1123：系统的选择器在域名被本应用接管后查不到浏览器）
    var externalBrowserPicker by remember { mutableStateOf<ExternalBrowserPicker?>(null) }
    // 主框架加载失败的提示（#1056）：null = 正常。只对通用浏览器生效，受控站点有自己的一套。
    var loadError by remember { mutableStateOf<String?>(null) }
    // 失败的那次请求的地址：重试时优先回到它（首次导航失败后 WebView.url 可能仍是空的，reload() 不一定有东西可重载）
    var failedUrl by remember { mutableStateOf<String?>(null) }
    // 错误页上的「重试」已发出、还在等新页面开始加载（#1056 审查）：这段时间错误页继续盖着但按钮换成加载圈，
    // 否则错误页一撤、WebView 自己先露出空白/原生错误页，等新一页开始加载才盖上中文错误页，看起来就是「闪一下」
    var retryPending by remember { mutableStateOf(false) }
    // 最近几次主框架开始加载的地址（onPageStarted 记录，按时间先后）。旧页面被新导航顶掉时 Chromium 会回一次
    // 旧地址的失败回调，那时 view.url 可能还没换成新地址；拿「已经开过的导航」判旧失败比只看 view.url 可靠（#1056 审查）：
    // 失败地址是更早开过的导航 → 过期回调，忽略；失败地址是最近开始加载的地址、或是它重定向后的新地址 → 当前失败，要报错。
    var startedNavigationUrls by remember { mutableStateOf(listOf<String>()) }
    // 每个访问方式（直连 / WebVPN）一份 cookie 仓库：声明的站点分布在两边时逐个同步
    val allCookieClients = remember(cookieClient, extraCookieClients) {
        (listOfNotNull(cookieClient) + extraCookieClients).distinctBy { it.cookieJar }
    }
    // #1056：普通内置浏览器只把学校域名白名单（与场馆 IP）的 cookie 注进 WebView，自动登录不能被任意 URL 触发。
    // 插件页（带账号代数，站点清单由插件清单声明）与受控站点（policy 非空）保持原有范围。
    val restrictToSchool = policy == null && expectedAccountEpoch == null
    // 外部带来的 cookie 仓库属于收集时的账号：切号后不再同步进共享的 CookieManager，返回 false
    fun syncExtraCookies(domains: List<String>): Boolean {
        if (expectedAccountEpoch != null && expectedAccountEpoch != com.xjtu.toolbox.account.AccountContext.switchEpoch) return false
        allCookieClients.forEach { syncCookiesToWebView(it, domains, restrictToSchool) }
        return true
    }
    if (policy == null) PidaiBrowserReport(webViewRef, { currentUrl }, { pageTitle })
    // 桌面版：只改写 viewport、不换 UA（统一认证登录态绑定 UA）
    var desktop by remember { mutableStateOf(DESKTOP_HOSTS.any { hostOf(initialUrl)?.endsWith(it) == true }) }
    val desktopState = rememberUpdatedState(desktop)
    val clipboard = LocalClipboard.current
    val isDark = LocalIsDarkTheme.current
    val darkState = rememberUpdatedState(isDark)
    val context = LocalContext.current
    fun openInSystemBrowser(url: String) {
        val plan = runCatching { planExternalBrowser(context, url) }.getOrDefault(ExternalBrowserPlan.Unavailable)
        when (plan) {
            is ExternalBrowserPlan.Launch -> if (!runCatching { launchExternalBrowser(context, url, plan.component) }.getOrDefault(false)) {
                com.xjtu.toolbox.platform.showBriefMessage("没有可用的浏览器")
            }
            is ExternalBrowserPlan.Pick -> externalBrowserPicker = ExternalBrowserPicker(
                url = url,
                options = plan.browsers.map { externalBrowserOption(context, it) },
            )
            ExternalBrowserPlan.Unavailable -> com.xjtu.toolbox.platform.showBriefMessage("没有可用的浏览器")
        }
    }

    val requireConfirmedStorage = policy != null || browserRequiresConfirmedStorage(
        initialUrl, thenUrl, hasAccountSession = site != null || allCookieClients.isNotEmpty(),
    )
    var storageReady by remember(requireConfirmedStorage, site, allCookieClients) { mutableStateOf(false) }
    var storageError by remember { mutableStateOf<String?>(null) }
    var storageWarning by remember { mutableStateOf<String?>(null) }
    var storageAttempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(storageAttempt, requireConfirmedStorage, site, allCookieClients) {
        storageReady = false
        storageError = null
        storageWarning = null
        isLoading = true
        progress = 10f
        // 屏障校验的基准代数：外部带了 cookie 仓库就用收集它们时的代数（CodeRabbit 三轮），
        // 否则退回启动时现取（内置入口没有外部仓库，行为不变）
        val epoch = expectedAccountEpoch ?: com.xjtu.toolbox.account.AccountContext.switchEpoch
        var preparationStarted = false
        try {
            // Native sessions and campus entries must not mix credentials with an unconfirmed profile.
            var needsUnconfirmedWarning = false
            if (demoProfile) {
                check(androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.MULTI_PROFILE)) {
                    "当前系统 WebView 不支持独立网页会话，请更新后重试。"
                }
            } else if (!WebViewAccountStorage.awaitReady(context, requireConfirmed = requireConfirmedStorage)) {
                needsUnconfirmedWarning = true
            }
            check(epoch == com.xjtu.toolbox.account.AccountContext.switchEpoch) { "账号已切换，请重新打开网页。" }
            if (policy != null) {
                preparationStarted = true
                policy.prepare()
            }
            check(policy?.active?.invoke() != false) { "账号已切换，请重新打开网页。" }
            if (needsUnconfirmedWarning) {
                val hasMultipleAccounts = runCatching {
                    com.xjtu.toolbox.account.AccountStore().list().size > 1
                }.getOrDefault(false)
                storageWarning = WebViewAccountStorage.unconfirmedWarning(
                    context = context,
                    requireConfirmed = requireConfirmedStorage,
                    hasMultipleAccounts = hasMultipleAccounts,
                )
            }
            storageReady = true
            // Hold the lease even if the WebView has not entered composition yet.
            if (policy != null) kotlinx.coroutines.awaitCancellation()
        } catch (error: kotlinx.coroutines.CancellationException) { throw error
        } catch (error: Exception) {
            isLoading = false
            storageError = error.message ?: "网页加载失败，请重试"
        } finally {
            if (preparationStarted && policy != null && policy.active()) policy.release()
        }
    }
    val scope = rememberCoroutineScope()
    val prepareSsoState = rememberUpdatedState(prepareWebSso)
    val currentUrlState = rememberUpdatedState(currentUrl)

    val saveHttpDownload = rememberUpdatedState { url: String, fallbackName: String, userAgent: String? ->
        if (policy?.active?.invoke() == false) return@rememberUpdatedState
        if (!url.startsWith("http://") && !url.startsWith("https://")) return@rememberUpdatedState
        val cookies = if (demoProfile) webViewRef?.let { androidx.webkit.WebViewCompat.getProfile(it).cookieManager } else CookieManager.getInstance()
        val cookie = runCatching { cookies?.getCookie(url) }.getOrNull()
        val referer = currentUrlState.value.ifBlank { url }
        val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
        scope.launch {
            if (policy?.active?.invoke() == false) return@launch
            com.xjtu.toolbox.platform.showBriefMessage("开始下载 ${fallbackName.ifBlank { "文件" }}")
            val ok = withContext(Dispatchers.IO) {
                if (policy?.active?.invoke() == false) return@withContext null
                ZyxfDownloader.download(
                    saver = AndroidZyxfSaver(context, LmsDownloadStore.CATEGORY_OTHER),
                    url = url,
                    fallbackName = fallbackName,
                    userAgent = userAgent,
                    cookie = cookie,
                    referer = referer,
                    cookieFor = { target ->
                        // 下载途中换了账号：不拿新账号的登录态接着下
                        if (com.xjtu.toolbox.account.AccountContext.switchEpoch != epoch || policy?.active?.invoke() == false) {
                            throw java.io.IOException("账号已切换")
                        }
                        runCatching { cookies?.getCookie(target) }.getOrNull()
                    },
                )
            }
            com.xjtu.toolbox.platform.showBriefMessage(if (ok != null) "已保存 ${ok.name}" else "下载失败")
        }
    }

    /**
     * 网页里 `<input type="file">` 的唯一入口是 [WebChromeClient.onShowFileChooser]。不实现它，
     * 点击「选择文件」一点反应都没有——思源学堂交作业上传附件就卡在这一步（本 App 不自己实现提交，
     * 只打开官方 h5 页面，所以那一页功能必须完整）。
     *
     * 回调要一直留到用户选完文件才回填，所以先挂在 Compose 状态上。用 MutableState 而不是局部变量，
     * 是为了让 ActivityResult 回调、WebView 内部（factory 里只创建一次）读到的是同一个格子。
     */
    val pendingFilePick = remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val callback = pendingFilePick.value ?: return@rememberLauncherForActivityResult
        pendingFilePick.value = null
        val data = result.data
        val clip = data?.clipData
        val single = data?.data
        val picked: Array<Uri>? = when {
            result.resultCode != android.app.Activity.RESULT_OK -> null
            // 多选走 clipData、单选走 data；两者都可能给，先看 clipData
            clip != null && clip.itemCount > 0 -> Array(clip.itemCount) { clip.getItemAt(it).uri }
            single != null -> arrayOf(single)
            else -> null
        }
        // 取消也必须回一次 null：WebView 内部在等这个回调，漏掉这一页的「选择文件」之后会彻底没反应
        callback.onReceiveValue(picked)
    }

    // 菜单里切了当前网站的深色开关后 +1，重新套一遍
    var darkRevision by remember { mutableIntStateOf(0) }
    LaunchedEffect(isDark, webViewRef, darkRevision) {
        webViewRef?.let {
            // 先登记文档开始脚本（之后每一页一开始就是深色），再给眼下这页套一遍
            WebViewNightMode.installEarly(it, isDark)
            WebViewNightMode.apply(it, isDark)
        }
    }
    val siteDarkOn = remember(currentUrl, darkRevision) { WebViewNightMode.enabledFor(currentUrl) }

    val initialHost = remember(initialUrl) { hostOf(initialUrl) }
    val cookieDomains = remember(initialHost, extraCookieDomains) {
        (extraCookieDomains + listOfNotNull(initialHost)).distinct()
    }

    // 进页先把统一认证的登录态补新（#1020，网站导航）：补完把新 TGC 重新注进 WebView。
    // 初始注入的那份可能早就过期了——App 各站点会话比统一认证活得久（#454、#918）。
    // [awaitWebSsoBeforeLoad]（#1056 学校链接）时首载等它跑完或超时，避免过期 TGC 直接落到登录页。
    val deferredInitialLoad = awaitWebSsoBeforeLoad && prepareWebSso != null
    var initialLoaded by remember(requireConfirmedStorage, site, cookieClient) {
        mutableStateOf(initialUrl.isNotBlank() && policy == null && !deferredInitialLoad)
    }
    val syncWarmUpCookies by rememberUpdatedState<() -> Unit>(newValue = {
        // 首载仍在等时由 loadCampusNow 注入，已导航时只补 Cookie，不替换当前网页。
        if (storageReady && (!deferredInitialLoad || initialLoaded)) {
            val domains = (cookieDomains + listOfNotNull(hostOf(currentUrl))).distinct()
            syncCookiesToWebView(site, domains, restrictToSchool)
            syncExtraCookies(domains)
        }
    })
    var ssoWarmUp by remember { mutableStateOf<Job?>(null) }
    var ssoReady by remember(awaitWebSsoBeforeLoad, prepareWebSso) {
        mutableStateOf(!awaitWebSsoBeforeLoad || prepareWebSso == null)
    }
    LaunchedEffect(prepareWebSso) {
        ssoWarmUp?.cancel()
        ssoWarmUp = null
        val prepare = prepareWebSso
        if (prepare == null) {
            ssoReady = true
            return@LaunchedEffect
        }
        val warmUp = scope.launch {
            try {
                prepare()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 补不上（没网、取消了短信验证）也照样能点，网页里还能自己登录
                Log.w(TAG, "web SSO warm-up failed: ${e.message}")
            }
            syncWarmUpCookies()
        }
        ssoWarmUp = warmUp
        if (awaitWebSsoBeforeLoad) {
            withTimeoutOrNull(SSO_WAIT_MS) { warmUp.join() }
            ssoReady = true
        }
    }

    LaunchedEffect(site, allCookieClients, cookieDomains, storageReady, deferredInitialLoad) {
        if (!storageReady || deferredInitialLoad) return@LaunchedEffect
        syncCookiesToWebView(site, cookieDomains, restrictToSchool)
        syncExtraCookies(cookieDomains)
    }

    // 返回：在网页里后退（跳过登录中转页），退到头就关掉浏览器。系统返回键 / 手势走这里，
    // 网页自己的「返回」按钮（history.back() / history.go(-n)）经 [WebBackBridge] 也走这里。
    val onBackState = rememberUpdatedState(onBack)
    val navigateBack: (Int) -> Unit = remember {
        { requested ->
            val web = webViewRef
            val steps = web?.let { if (requested <= 1) backStepsSkippingAuth(it) else backStepsOrNull(it, requested) }
            if (web != null && steps != null) web.goBackOrForward(-steps) else onBackState.value()
        }
    }
    // 从「网站导航」点开校内站点：等统一认证补新跑完、把新 cookie 注进 WebView 再加载（#1020）。
    // 同一时刻只认最后一次点击：连点、改点外链都以最新的为准（旧的那次直接取消，别补新完把用户带回旧页）。
    var pendingCampusOpen by remember { mutableStateOf<Job?>(null) }
    fun cancelPendingCampusOpen() {
        pendingCampusOpen?.cancel()
        pendingCampusOpen = null
    }
    fun loadCampusNow(view: WebView, url: String) {
        // 路由与取票必须来自同一个有效绑定（可能在页面打开后换过网，见 #1015）：先抓一次 backend 快照，
        // 再用这同一份快照决定「直连还是网关地址」并取它的 cookie——分成两次读会在中间换绑时错配，
        // 出现「从网关客户端同步 cookie，却加载直连地址」。
        val backend = site?.backend
        val target = campusLoadTarget(url, backend?.accessMode == com.xjtu.toolbox.auth.AccessMode.WEBVPN)
        val domains = listOfNotNull(hostOf(target))
        syncCookiesToWebView(backend?.client, domains, restrictToSchool)
        if (!syncExtraCookies(domains)) {
            isLoading = false
            com.xjtu.toolbox.platform.showBriefMessage("账号已切换，请重新打开网页")
            onBackState.value()
            return
        }
        view.loadUrl(target)
    }
    // 地址后到：WebView 已建好但当时没有可加载的，这时补加载
    // （#1056：awaitWebSsoBeforeLoad 时首载统一由这里等 ssoReady，factory 里不再提前 loadUrl）
    LaunchedEffect(initialUrl, webViewRef, storageReady, ssoReady, deferredInitialLoad) {
        if (!storageReady) return@LaunchedEffect
        val web = webViewRef ?: return@LaunchedEffect
        if (initialLoaded || initialUrl.isBlank() || (deferredInitialLoad && !ssoReady)) return@LaunchedEffect
        if (policy != null && !policy.permits(initialUrl)) return@LaunchedEffect
        if (web is GestureLockedWebView && !web.checkBinding()) return@LaunchedEffect
        initialLoaded = true
        if (deferredInitialLoad) {
            loadCampusNow(web, normalizeUrl(initialUrl))
            return@LaunchedEffect
        }
        syncCookiesToWebView(site, cookieDomains, restrictToSchool)
        syncExtraCookies(cookieDomains)
        web.loadUrl(normalizeUrl(initialUrl))
    }

    fun openCampusAfterWarmUp(view: WebView, url: String) {
        cancelPendingCampusOpen()
        val warmUp = ssoWarmUp
        // 补新早就跑完了（或根本不需要补）：直接带新 cookie 加载，不必多等一个协程
        if (warmUp == null || warmUp.isCompleted) {
            loadCampusNow(view, url)
            return
        }
        isLoading = true
        progress = 10f
        val launched = scope.launch {
            warmUp.join()
            if (!isActive) return@launch
            pendingCampusOpen = null
            loadCampusNow(view, url)
        }
        pendingCampusOpen = launched
    }
    // 受控站点正在进行中（如跑步）：先问页面能不能走，不能就弹确认，免得误触中断
    var confirmLeave by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guarded(leave: () -> Unit) {
        val guard = policy?.leaveGuard
        val web = webViewRef
        if (policy == null || !policy.busy(web?.url ?: currentUrl)) return leave()
        if (guard == null || web == null) {
            confirmLeave = leave
            return
        }
        web.evaluateJavascript(guard) { result -> if (result == "false") leave() else confirmLeave = leave }
    }
    val guardedNavigateBack = rememberUpdatedState<(Int) -> Unit> { steps -> guarded { navigateBack(steps) } }
    val guardedClose = rememberUpdatedState<() -> Unit> { guarded { onBackState.value() } }
    BackHandler { guardedNavigateBack.value(1) }
    val pageScript = rememberUpdatedState(policy?.pageScript)
    val locationRequest = remember { mutableStateOf<Pair<String, GeolocationPermissions.Callback>?>(null) }
    fun canGrantLocation(origin: String): Boolean = policy?.location == true &&
        policy.permits(origin) && policy.permits(webViewRef?.url.orEmpty()) &&
        browserLocationOriginAllowed(origin, webViewRef?.url, allowedOrigins, allowSubdomains)
    fun answerLocation(granted: Boolean) {
        locationRequest.value?.let { (origin, callback) -> callback.invoke(origin, granted && canGrantLocation(origin), false) }
        locationRequest.value = null
    }
    val locationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) com.xjtu.toolbox.platform.showBriefMessage("请在应用设置中允许精确定位，再重试网页定位")
        answerLocation(granted)
    }
    fun injectPage(view: WebView, url: String) {
        if (policy != null && !policy.permits(url)) return
        if (!isOriginAllowed(url, allowedOrigins, allowSubdomains)) return
        val busy = policy?.busy?.invoke(url) == true
        if (view is GestureLockedWebView) view.setPageBusy(busy) else view.keepScreenOn = busy
        pageScript.value?.invoke(url)?.let { view.evaluateJavascript(it, null) }
    }

    Scaffold(
        topBar = {
            // 微信内置浏览器那样：关闭 · 标题和域名 · 更多。不提供地址栏：要打开网址走全局搜索
            Surface(color = MiuixTheme.colorScheme.surface) {
                Column(Modifier.statusBarsPadding()) {
                    Row(
                        Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CouiToolbarActionButton(onClick = { guarded(onBack) }) {
                            Icon(Icons.Default.Close, contentDescription = "关闭")
                        }
                        run {
                            val host = remember(currentUrl) { displayHost(currentUrl) }
                            Column(
                                Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    pageTitle,
                                    style = MiuixTheme.textStyles.body1,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (host.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (currentUrl.startsWith("https://", ignoreCase = true)) {
                                        Icon(
                                            Icons.Default.Lock, contentDescription = null,
                                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                            modifier = Modifier.size(11.dp),
                                        )
                                        Spacer(Modifier.width(3.dp))
                                    }
                                    Text(
                                        host,
                                        style = MiuixTheme.textStyles.footnote2,
                                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                        maxLines = 1,
                                    )
                                    if (WebVpnUtil.isWebVpnUrl(currentUrl)) {
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            "WebVPN",
                                            style = MiuixTheme.textStyles.footnote2,
                                            color = MiuixTheme.colorScheme.primary,
                                            modifier = Modifier
                                                .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
                                                .padding(horizontal = 4.dp),
                                        )
                                    }
                                }
                            }
                        }
                        // 菜单不采窗口：采样会把 WebView 录进离屏层，网页当场变灰块、闪烁
                        Box { com.xjtu.toolbox.ui.glass.coui.menu.WithoutCouiMenuBackdrop {
                            com.xjtu.toolbox.ui.glass.CouiIconMenu(
                                expanded = menuOpen,
                                onExpandedChange = { menuOpen = it },
                                icon = { Icon(Icons.Default.MoreHoriz, contentDescription = "更多") },
                            ) {
                                val isWeb = currentUrl.startsWith("http", ignoreCase = true)
                                // 点任一项都由菜单自己先收起，再走动作
                                option("刷新", icon = Icons.Default.Refresh) { guarded { webViewRef?.reload() } }
                                option(
                                    if (desktop) "切回手机版" else "桌面版",
                                    icon = Icons.Default.DesktopWindows,
                                ) {
                                    guarded {
                                        desktop = !desktop
                                        // 关掉要重载才能拿回页面原来的 viewport
                                        webViewRef?.let { if (desktop) it.evaluateJavascript(DESKTOP_VIEWPORT_JS, null) else it.reload() }
                                    }
                                }
                                // 深色下才有意义；登录 / 验证码页本来就不变暗，不给开关
                                if (isWeb && isDark && !WebViewNightMode.shouldSkip(currentUrl)) {
                                    val on = siteDarkOn
                                    option(
                                        if (on) "此网站不用深色" else "此网站使用深色",
                                        icon = if (on) Icons.Default.LightMode else Icons.Default.DarkMode,
                                    ) {
                                        WebViewNightMode.setEnabledFor(currentUrl, !on)
                                        darkRevision++
                                    }
                                }
                                if (isWeb) {
                                    // 分享：纯文字「网页标题 + 链接」，走系统分享面板
                                    option("分享", icon = Icons.Default.Share) {
                                        shareWebPage(context, pageTitle, browserActionUrl(currentUrl))
                                    }
                                    if (onAskAgent != null) option("问小岱", icon = Icons.Default.SmartToy) {
                                        val title = pageTitle
                                        val link = browserActionUrl(currentUrl)
                                        val needsLogin = WebVpnUtil.isWebVpnUrl(currentUrl)
                                        val send = { text: String -> onAskAgent(com.xjtu.toolbox.agent.AgentForward.webPage(title, link, text, needsLogin)) }
                                        // 带上页面上显示的文字：链接要登录或走 WebVPN 时小岱自己打不开。
                                        // innerText 不含输入框里填的内容（密码之类）
                                        webViewRef?.evaluateJavascript(PAGE_TEXT_JS) { raw ->
                                            send(runCatching { com.xjtu.toolbox.util.AppJson.parseToJsonElement(raw).jsonPrimitive.content }.getOrDefault(""))
                                        } ?: send("")
                                    }
                                    // 校内站在校外打不开：换成网关地址重开，网关会话由网页自己走统一认证
                                    if (policy == null && !demoProfile && !WebVpnUtil.isWebVpnUrl(currentUrl)) option("通过 WebVPN 打开", icon = Icons.Default.VpnKey) {
                                        // 首载还在等统一认证补新（#1056）时用户自己选了去处：作废这次延迟首载，
                                        // 否则补新一结束，LaunchedEffect 会把网关页换回 initialUrl。
                                        // 只有真把网关地址交给 WebView 了才作废——存储还没就绪时 WebView 尚未创建（webViewRef 为 null），
                                        // 这时置位会让工厂和延迟首载都跳过加载，页面永远空白；那种情况下保持延迟首载，用户首载原地址。
                                        val web = webViewRef
                                        if (web != null) {
                                            if (web is GestureLockedWebView && !web.checkBinding()) return@option
                                            val target = WebVpnUtil.toVpnUrl(browserActionUrl(currentUrl))
                                            val domains = listOfNotNull(hostOf(target))
                                            syncCookiesToWebView(site, domains, restrictToSchool)
                                            if (!syncExtraCookies(domains)) return@option
                                            initialLoaded = true
                                            web.loadUrl(target)
                                        }
                                    }
                                    // 「在外部浏览器打开」：把网页交给另一个 App。本应用现在可能已被用户设为学校链接的默认处理者，
                                    // 裸 ACTION_VIEW 会被系统解析回自己；而系统选择器在域名被接管后又查不到浏览器（#1123）。
                                    // 这里显式拉起外部浏览器，有多个时弹应用内选择单，见 ExternalBrowser.kt。
                                    option("在外部浏览器打开", icon = Icons.AutoMirrored.Filled.OpenInNew) {
                                        openInSystemBrowser(browserActionUrl(currentUrl))
                                    }
                                }
                            }
                        } }
                    }
                    // 进度条贴着顶栏下沿；不加载时留一条同高的空白，网页不会跟着上下跳
                    Box(Modifier.fillMaxWidth().height(2.dp)) {
                        if (isLoading) {
                            LinearProgressIndicator(
                                progress = progress / 100f,
                                modifier = Modifier.fillMaxWidth(),
                                height = 2.dp,
                                colors = ProgressIndicatorDefaults.progressIndicatorColors(backgroundColor = Color.Transparent)
                            )
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (!storageReady) {
            storageError?.let { message ->
                val externalUrl = if (policy == null && !demoProfile) {
                    browserActionUrl(initialUrl).toHttpUrlOrNull()?.toString()
                } else null
                ErrorState(
                    message = message,
                    onRetry = { storageAttempt++ },
                    modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                    secondaryAction = if (externalUrl != null) {
                        { TextLink("用系统浏览器打开", onClick = { openInSystemBrowser(externalUrl) }) }
                    } else null,
                )
            }
        } else Box(Modifier.fillMaxSize()) {
            AndroidView(
            factory = { context ->
                (if (policy != null) GestureLockedWebView(context) else WebView(context)).apply {
                    if (demoProfile) androidx.webkit.WebViewCompat.setProfile(this, DEMO_WEB_PROFILE)
                    layoutParams = ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    // 受控站点不混入 http 资源；通用浏览器按兼容模式（https 页面里的 http 脚本、表单不加载，图片照常），
                    // 不再整页放开。缩放交给页面自己（地图手势会和 WebView 内置缩放打架）
                    settings.mixedContentMode = if (policy != null) WebSettings.MIXED_CONTENT_NEVER_ALLOW else WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    settings.builtInZoomControls = policy == null
                    settings.displayZoomControls = false
                    settings.setSupportZoom(policy == null)
                    // 和 OkHttp 同一串：注进来的统一认证登录态绑定 UA，不一致就会被当成没登录
                    settings.userAgentString = APP_UA
                    // 教务处附件是 target="_blank"。不开的话点击会被吞掉；开了必须自己接 onCreateWindow。
                    settings.setSupportMultipleWindows(true)
                    settings.javaScriptCanOpenWindowsAutomatically = policy == null
                    settings.setGeolocationEnabled(policy?.location == true)

                    val cookieManager = if (demoProfile) androidx.webkit.WebViewCompat.getProfile(this).cookieManager
                    else CookieManager.getInstance()
                    cookieManager.setAcceptThirdPartyCookies(this, policy == null && !demoProfile)

                    webViewClient = object : WebViewClient() {
                        /** 自动跳过 WebVPN 登录前页的次数上限：统一认证失败时网关会再把人送回来，别来回兜圈。 */
                        private var webVpnAutoLogins = 0

                        /** 还没跳去 [thenUrl]：等首个页面加载完、且已经离开登录页（登录页上要用户自己输）。 */
                        private var thenPending = thenUrl.isNotBlank()

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (policy == null) return null
                            val allowed = if (request.isForMainFrame) policy.permits(request.url.toString()) else policy.active()
                            // 此回调运行在 WebView 工作线程，控制器只能在主线程释放。
                            if (!allowed && view is GestureLockedWebView) view.post { view.checkBinding() }
                            return if (allowed) null else WebResourceResponse("text/plain", "utf-8", 403, "Forbidden",
                                emptyMap(), java.io.ByteArrayInputStream(byteArrayOf()))
                        }

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            // 单页应用换路由不触发 onPageFinished，这里补一次
                            if (policy != null && url != null) {
                                (view as? GestureLockedWebView)?.pageChanged?.invoke(url)
                                currentUrl = url
                                injectPage(view, url)
                            }
                        }

                        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                            (view as? GestureLockedWebView)?.disposeBinding()
                            return view.recoverFromRendererGone {
                                webViewRef = null
                                com.xjtu.toolbox.platform.showBriefMessage("网页崩溃了，已关闭")
                                onBack()
                            }
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            super.onPageStarted(view, url, favicon)
                            (view as? GestureLockedWebView)?.pageChanged?.invoke(null)
                            if (policy != null && !policy.permits(url.orEmpty())) {
                                view?.stopLoading()
                                return
                            }
                            isLoading = true
                            loadError = null
                            retryPending = false
                            if (!url.isNullOrBlank()) startedNavigationUrls = (startedNavigationUrls + url).takeLast(8)
                            // 页面自己跳走了（后退、点别的链接、脚本跳转）：等补新的那次点击作废
                            cancelPendingCampusOpen()
                            url?.let {
                                // 微信小程序入口页 servicewechat.com 在 WebView 里无法真正打开，提示用户去外部浏览器
                                val host = hostOf(it)
                                if (host == "servicewechat.com" || host?.endsWith(".servicewechat.com") == true) {
                                    com.xjtu.toolbox.platform.showBriefMessage("小程序链接请用外部浏览器打开")
                                }
                                syncCookiesToWebView(site, listOfNotNull(host), restrictToSchool)
                                if (!syncExtraCookies(listOfNotNull(host))) {
                                    view?.stopLoading()
                                    com.xjtu.toolbox.platform.showBriefMessage("账号已切换，请重新打开网页")
                                    onBack()
                                    return
                                }
                                currentUrl = it
                            }
                            view?.let { WebViewNightMode.prepare(it, url, darkState.value) }
                        }

                        /**
                         * 主框架加载失败（#1056）：给错误页和重试，不留一张空白页。
                         *
                         * 只对通用浏览器（policy == null）生效。旧页面被新导航顶掉时 Chromium 也会回一次失败
                         * （错误码可能是 -1），这时 WebView 的当前地址已经换成了新页面，按失败地址比对后忽略。
                         */
                        override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                            super.onReceivedError(view, request, error)
                            if (policy != null || view == null || request == null || error == null) return
                            if (!request.isForMainFrame) return
                            val failing = request.url?.toString().orEmpty().trim()
                            val current = runCatching { view.url }.getOrNull().orEmpty().trim()
                            if (isStaleMainFrameFailure(failing, current, startedNavigationUrls)) return
                            val message = browserLoadErrorMessage(isMainFrame = true, errorCode = error.errorCode) ?: return
                            isLoading = false
                            retryPending = false
                            failedUrl = failing.takeIf { it.isNotEmpty() } ?: current.takeIf { it.isNotEmpty() }
                            loadError = message
                        }

                        /**
                         * POST 结果页重载时 WebView 默认会取消重发（`dontResend.sendToTarget()`），而且不一定会再回调
                         * onPageStarted / onReceivedError；那样错误页的「重试」会一直停在加载圈（#1056 审查）。
                         * 这里不自动重发（可能重复提交），而是先把「重试中」状态复原，让用户看到原来的中文错误页
                         * 并可再次点重试（reload 仍由 WebView 自己的历史语义决定是否重发）。
                         */
                        override fun onFormResubmission(view: WebView?, dontResend: android.os.Message?, resend: android.os.Message?) {
                            retryPending = false
                            isLoading = false
                            dontResend?.sendToTarget()
                        }

                        override fun onPageFinished(view: WebView?, url: String?) {
                            super.onPageFinished(view, url)
                            isLoading = false
                            // 重试后新页面加载完成：错误页可以收了（正常页面早已由 onPageStarted 收掉；走到这里多是重定向/空页等边界）
                            retryPending = false
                            if (policy == null) view?.evaluateJavascript(WebBackBridge.HOOK_JS, null)
                            url?.let { currentUrl = it }
                            view?.let { WebViewNightMode.apply(it, darkState.value) }
                            if (desktopState.value && url != null && !isAuthHop(url)) view?.evaluateJavascript(DESKTOP_VIEWPORT_JS, null)
                            if (thenPending && url != null && !isAuthHop(url)) {
                                thenPending = false
                                val target = normalizeUrl(thenUrl)
                                if (policy == null || policy.permits(target)) {
                                    if (deferredInitialLoad && view != null) loadCampusNow(view, target)
                                    else view?.loadUrl(target)
                                }
                            }
                            if (policy != null && view != null && url != null) injectPage(view, url)
                        }

                        override fun shouldOverrideUrlLoading(
                            view: WebView?,
                            request: WebResourceRequest?
                        ): Boolean {
                            val url = request?.url?.toString() ?: return false
                            // 先检查受控站点，避免通过 WebVPN、下载或外部协议绕过主框架限制。
                            if (policy != null) return !policy.permits(url) ||
                                !isOriginAllowed(url, allowedOrigins, allowSubdomains)
                            // WebVPN 网关的「登录前页」（/login，不带参数）只有一颗「登录」按钮，
                            // 按下去就是 /login?cas_login=true：走统一认证，拿到 ticket 后网关按事先记下的
                            // 目标地址跳回去。网关会话过期时直接替用户按下这一步，不在中间停一页。
                            if (demoProfile && request.isForMainFrame && WebVpnUtil.isWebVpnUrl(url)) return true
                            if (request.isForMainFrame && url.toHttpUrlOrNull()?.let(WebVpnUtil::isLoginLanding) == true &&
                                webVpnAutoLogins < 2
                            ) {
                                webVpnAutoLogins++
                                view?.loadUrl(WebVpnUtil.WEBVPN_LOGIN_URL)
                                return true
                            }
                            // 验证码一次性地址：拦在 WebView 发出 GET 之前，只由 App 请求一次。
                            if (isCmsOneShotDownload(url)) {
                                val name = URLUtil.guessFileName(url, null, null)
                                saveHttpDownload.value(url, name, view?.settings?.userAgentString)
                                return true
                            }
                            if (url.startsWith("http://") || url.startsWith("https://")) {
                                // 主框架跳到白名单外：拦下来，别把用户带出插件声明的站点
                                if (request.isForMainFrame &&
                                    !isOriginAllowed(url, allowedOrigins, allowSubdomains)
                                ) {
                                    com.xjtu.toolbox.platform.showBriefMessage("这个插件只能待在 ${allowedOrigins.joinToString("、")} 里")
                                    return true
                                }
                                // 「网站导航」里点开的校内链接：等统一认证补新跑完、注完新 cookie 再加载（#1020）。
                                // 必须是用户手势：第三方目录脚本自己跳去校内地址时，不替它升级成带补新会话的请求
                                if (request.isForMainFrame && !request.isRedirect && request.hasGesture() &&
                                    prepareSsoState.value != null &&
                                    needsCampusWarmUp(view?.url ?: currentUrl, url)
                                ) {
                                    val target = view ?: return false
                                    openCampusAfterWarmUp(target, url)
                                    return true
                                }
                                // 只有主框架导航才代表用户改了去处；子框架（iframe）的请求不该取消主页面上的等待
                                if (request.isForMainFrame) cancelPendingCampusOpen()
                                return false
                            }
                            // 自定义 scheme 交给系统；真要把回退页加载进主页面时才作废等补新的那次导航
                            openExternalScheme(
                                context, url, view,
                                userGesture = request.hasGesture(),
                                allowedOrigins = allowedOrigins,
                                allowSubdomains = allowSubdomains,
                            ) {
                                cancelPendingCampusOpen()
                            }
                            return true
                        }
                    }

                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress.toFloat()
                        }

                        override fun onReceivedTitle(view: WebView?, title: String?) {
                            title?.let { pageTitle = it }
                        }

                        override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                            answerLocation(false)
                            if (!canGrantLocation(origin)) {
                                callback.invoke(origin, false, false); return
                            }
                            locationRequest.value = origin to callback
                            locationPermission.launch(arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION, android.Manifest.permission.ACCESS_COARSE_LOCATION))
                        }

                        override fun onGeolocationPermissionsHidePrompt() { answerLocation(false) }

                        override fun onCreateWindow(
                            view: WebView?,
                            isDialog: Boolean,
                            isUserGesture: Boolean,
                            resultMsg: android.os.Message?
                        ): Boolean {
                            // Reject popups explicitly so target=_blank cannot replace the run page.
                            if (policy != null) return false
                            val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                            val parent = view ?: return false
                            val tmp = WebView(parent.context)
                            if (demoProfile) androidx.webkit.WebViewCompat.setProfile(tmp, DEMO_WEB_PROFILE)
                            tmp.webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    v: WebView?,
                                    req: WebResourceRequest?
                                ): Boolean {
                                    val u = req?.url?.toString() ?: return true
                                    when {
                                        demoProfile && (WebVpnUtil.isWebVpnUrl(u) ||
                                            !isOriginAllowed(u, allowedOrigins, allowSubdomains)) -> Unit
                                        isCmsOneShotDownload(u) -> {
                                            val name = URLUtil.guessFileName(u, null, null)
                                            saveHttpDownload.value(u, name, parent.settings.userAgentString)
                                        }
                                        // 网站导航里点向校内站点：先等统一认证补新，再把新 cookie 注进去加载（#1020）。
                                        // 只认用户手势点开的窗口（target=_blank）；脚本开的窗口不替它升级会话
                                        u.startsWith("http://") || u.startsWith("https://") ->
                                            if (isUserGesture && prepareSsoState.value != null &&
                                                needsCampusWarmUp(parent.url ?: currentUrl, u)
                                            ) {
                                                openCampusAfterWarmUp(parent, u)
                                            } else {
                                                cancelPendingCampusOpen()
                                                parent.loadUrl(u)
                                            }
                                        // loadUrl 不经过 shouldOverrideUrlLoading，自定义 scheme 在这里直接交给系统
                                        else -> openExternalScheme(
                                            context, u, parent,
                                            userGesture = isUserGesture || req.hasGesture(),
                                            allowedOrigins = allowedOrigins,
                                            allowSubdomains = allowSubdomains,
                                        ) { cancelPendingCampusOpen() }
                                    }
                                    tmp.destroy()
                                    return true
                                }
                            }
                            transport.webView = tmp
                            resultMsg.sendToTarget()
                            return true
                        }

                        /** 网页自己调 `window.close()`（「关闭」「完成」一类按钮）：照着关掉浏览器。 */
                        override fun onCloseWindow(window: WebView?) {
                            if (policy == null && window === webViewRef) guardedClose.value()
                        }

                        /**
                         * 网页点了 `<input type="file">`。不覆写这一条，WebView 默认什么都不做，
                         * 页面上看起来就是「按钮坏了」。
                         */
                        override fun onShowFileChooser(
                            view: WebView?,
                            filePathCallback: ValueCallback<Array<Uri>>?,
                            fileChooserParams: FileChooserParams?
                        ): Boolean {
                            val callback = filePathCallback ?: return false
                            // 上一回没接完的先作废，否则那一页会一直等上一次的结果
                            pendingFilePick.value?.onReceiveValue(null)
                            pendingFilePick.value = callback
                            // 选整个文件夹（webkitdirectory）：系统选择器给不出网页能用的一组文件，说清楚
                            if (fileChooserParams?.mode == FileChooserParams.MODE_OPEN_FOLDER) {
                                pendingFilePick.value = null
                                callback.onReceiveValue(null)
                                com.xjtu.toolbox.platform.showBriefMessage("这个网页想选整个文件夹，暂不支持")
                                return true
                            }
                            if (runCatching { filePicker.launch(webFileChooserIntent(fileChooserParams)) }.isFailure) {
                                pendingFilePick.value = null
                                callback.onReceiveValue(null)
                                com.xjtu.toolbox.platform.showBriefMessage("没有可用的文件选择器")
                            }
                            return true
                        }
                    }

                    if (this is GestureLockedWebView && policy != null) bindSite(policy)
                    webViewRef = this
                    // Android exposes JavaScript interfaces to every frame, including embedded origins.
                    if (policy == null) {
                        addJavascriptInterface(WebBackBridge(this) { steps ->
                            if (webViewRef === this) guardedNavigateBack.value(steps)
                        }, WebBackBridge.NAME)
                    }

                    setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
                        if (url.startsWith("blob:")) {
                            com.xjtu.toolbox.platform.showBriefMessage("无法保存此链接，请用系统浏览器打开")
                            return@setDownloadListener
                        }
                        val name = runCatching {
                            URLUtil.guessFileName(url, contentDisposition, mimeType)
                        }.getOrNull().orEmpty()
                        saveHttpDownload.value(url, name, userAgent)
                    }

                    // 加载 URL（受控站点要等 prepare 完成；#1056 等统一认证补新的走下面的补加载那一路）
                    if (initialUrl.isNotBlank() && policy == null && !deferredInitialLoad) {
                        val normalizedInitialUrl = normalizeUrl(initialUrl)
                        // 第一次请求之前先把 App 的会话 cookie 注进来。上面的 LaunchedEffect 也会同步，
                        // 但它要等这一帧组合提交之后才跑，比这里的 loadUrl 晚：WebVPN 打开转换后的网址时，
                        // 第一个请求不带网关票据，被 302 到网关的登录前页，要用户再点一次「登录」
                        // （那时 onPageStarted 已经把 cookie 补进去了，所以一点就过）。
                        syncCookiesToWebView(site, cookieDomains, restrictToSchool)
                        syncExtraCookies(cookieDomains)
                        Log.d(TAG, "load initialUrl=${normalizedInitialUrl.redactUrl()}")
                        loadUrl(normalizedInitialUrl)
                    }
                }
            },
            onRelease = { view ->
                (view as? GestureLockedWebView)?.disposeBinding()
                if (webViewRef === view) webViewRef = null
                answerLocation(false)
                view.keepScreenOn = false
                // 关页面时还挂着一个没回来的选择器回调就作废它，别留悬空引用
                pendingFilePick.value?.onReceiveValue(null)
                pendingFilePick.value = null
                view.releaseSafely(listOf(WebBackBridge.NAME))
            },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
            )
            // 主框架加载失败的错误页（#1056）：盖在 WebView 上，WebView 本身保留着。
            // 「重试」后错误页先不撤（retrying = true，按钮转成加载圈），等新页面真的开始加载（onPageStarted）或再次失败
            // 才由回调收尾——不让 WebView 在重载期间露出自己的空白页 / 原生错误页再被中文错误页盖回去（#1056 审查）。
            loadError?.let { message ->
                Surface(
                    modifier = Modifier.fillMaxSize().padding(padding),
                    color = MiuixTheme.colorScheme.surface,
                ) {
                    com.xjtu.toolbox.ui.components.ErrorState(
                        message = message,
                        retrying = retryPending,
                        onRetry = {
                            // 重试已经发出、还在等回调（onPageStarted / onReceivedError / onPageFinished）收尾时忽略重复点击
                            if (retryPending) return@ErrorState
                            val web = webViewRef
                            // WebView 已经没了（页面被销毁 / 渲染进程崩溃回收）：没有回调会来收尾，直接复原按钮，别卡在加载圈
                            if (web == null) {
                                retryPending = false
                                return@ErrorState
                            }
                            retryPending = true
                            isLoading = true
                            val failed = failedUrl
                            // 重试的是「失败的那个地址」，不是 WebView 此刻报出来的页面（#1056 审查）：从页面 A 点向 B 失败时
                            // view.url 可能仍是 A（内核还没换），以前只在 current 为空 / about:blank 时才 loadUrl(failed)，
                            // 结果 reload() 重载的是 A、把 B 的失败页撤掉却根本没重试 B。现在只有「当前地址就是失败地址」
                            // 才走 reload()（保留原始请求 / POST 语义），否则明确 loadUrl 失败地址。
                            val current = runCatching { web.url }.getOrNull().orEmpty().trim()
                            if (!failed.isNullOrEmpty() && current != failed) {
                                web.loadUrl(failed)
                            } else {
                                web.reload()
                            }
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            // 渲染在 loadError 之上，避免首载失败时遮住单次跨账号存储清理提示
            storageWarning?.let { message ->
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(padding)
                        .padding(12.dp)
                        .clickable { storageWarning = null },
                    shape = RoundedCornerShape(14.dp),
                    color = MiuixTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
                ) {
                    Text(
                        text = message,
                        style = MiuixTheme.textStyles.footnote1,
                        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
        }
        top.yukonga.miuix.kmp.overlay.OverlayDialog(show = confirmLeave != null, title = "确认离开？", summary = policy?.leaveMessage,
            onDismissRequest = { confirmLeave = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                top.yukonga.miuix.kmp.basic.TextButton("留在页面", { confirmLeave = null }, modifier = Modifier.fillMaxWidth())
                top.yukonga.miuix.kmp.basic.TextButton("仍要离开", { val leave = confirmLeave; confirmLeave = null; leave?.invoke() }, modifier = Modifier.fillMaxWidth(),
                    colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors())
            }
        }
        // 有多个外部浏览器可选时由应用内挑（#1123）：系统选择器在域名被本应用接管后查不到浏览器，见 ExternalBrowser.kt。
        // 必须写在 Scaffold 的内容作用域里：MIUIX 的 Overlay* 靠组合里最近的 Scaffold 宿主渲染，写在它外面
        // （根层）拿不到宿主，弹层静默不出现——点了「在外部浏览器打开」什么都不发生。
        val picker = externalBrowserPicker
        if (picker != null) {
            OverlayBottomSheet(
                show = true,
                title = "选择浏览器",
                onDismissRequest = { externalBrowserPicker = null },
            ) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
                    picker.options.forEach { option ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    externalBrowserPicker = null
                                    if (!runCatching { launchExternalBrowser(context, picker.url, option.component) }.getOrDefault(false)) {
                                        com.xjtu.toolbox.platform.showBriefMessage("没有可用的浏览器")
                                    }
                                }
                                .padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val icon = option.icon
                            if (icon != null) {
                                Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(32.dp))
                            } else {
                                Icon(
                                    Icons.AutoMirrored.Filled.OpenInNew,
                                    contentDescription = null,
                                    tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                            Spacer(Modifier.width(14.dp))
                            Text(
                                option.label,
                                style = MiuixTheme.textStyles.body1,
                                color = MiuixTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 默认按桌面版打开的站点：电子凭证平台的表单只按桌面宽度排，手机宽度下文字挤成竖排。 */
private val DESKTOP_HOSTS = listOf("dzpz.xjtu.edu.cn")

/**
 * `onReceivedError` 里判断这次主框架失败是不是「旧页面被新导航顶掉」留下的过期回调，该忽略（#1056 审查）。
 *
 * @param failing 失败回调里带的请求地址
 * @param current 回调这一刻 `WebView.url`（可能还是旧页 A，也可能已换成新页，因厂商内核而异）
 * @param started 本次页面里按时间先后记录的主框架 `onPageStarted` 地址（最近的在后）
 *
 * 口径（据 Chromium 源码 `AwWebContentsObserver` / `AwContentsClientBridge`：`onPageStarted` 只在导航**提交**时发，
 * 被取消 / 被顶掉的旧导航不回调 `onReceivedError`；而失败时会在 `onReceivedError` 之前先补发一次 `onPageStarted(failing)`）：
 * - 失败地址就是最近一次开始加载的地址 → 当前失败，要报错；
 * - 失败地址是更早开始加载过的页面（`started` 里排在最近一次之前的地址）→ 过期回调，忽略；
 * - 失败地址从未开始加载过（如最近地址重定向到 C 后 C 失败）→ 当前失败，要报错；
 * - 没有 `onPageStarted` 记录时退回老口径：`WebView.url` 已换成别的非空地址才当过期。
 * 典型场景：页面 A 已显示，点向 B，B 是最近开始加载的地址而 `view.url` 仍是 A → 不忽略，出中文错误页（以前会被丢掉）。
 * 「B 重定向回 A 后失败」在真机上会先收到 `onPageStarted(A)`，`started` 末尾就是 A，不会被误判成过期。
 */
internal fun isStaleMainFrameFailure(failing: String, current: String, started: List<String>): Boolean {
    val f = failing.trim()
    if (f.isEmpty()) return false
    val list = started.map { it.trim() }.filter { it.isNotEmpty() }
    val active = list.lastOrNull()
    if (active != null) {
        if (f == active) return false
        return f in list.dropLast(1)
    }
    val c = current.trim()
    return c.isNotEmpty() && c != "about:blank" && f != c
}

/** 把 viewport 改成 1280 宽；配合 useWideViewPort / loadWithOverviewMode 缩到整屏，可双指放大。 */
private const val DESKTOP_VIEWPORT_JS = """(function(){var m=document.querySelector('meta[name=viewport]');
if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}
m.content='width=1280';})()"""

/**
 * 返回要退几步：从当前往前找第一个不是登录中转页的历史项。统一认证、WebVPN 登录前页、带
 * CAS ticket 的回调这类页面一打开就自动跳走，退到它们身上等于马上又被送回来，所以一并跳过。
 * 前面没有正经页面时返回 null，由调用方关掉浏览器。
 */
private fun backStepsSkippingAuth(web: WebView): Int? {
    val history = web.copyBackForwardList()
    for (i in history.currentIndex - 1 downTo 0) {
        if (!isAuthHop(history.getItemAtIndex(i).url)) return history.currentIndex - i
    }
    return null
}

/** 网页要退 [requested] 步：历史里够退就照退，不够（直接打开的那一页上点了网页的返回）返回 null，由调用方关掉浏览器。 */
private fun backStepsOrNull(web: WebView, requested: Int): Int? =
    requested.takeIf { web.copyBackForwardList().currentIndex - it >= 0 }

/**
 * 接住网页自己的「返回」。
 *
 * 学堂 h5 这类单页应用左上角的返回调的是 `history.back()`；从 App 直接打开某一页（比如作业提交页）时
 * 前面没有历史，浏览器内核什么都不做，用户就卡在那一页、只能点顶栏的关闭。这里把
 * `history.back()` / `history.go(-n)` 换成问原生要不要退：有历史就照常退（同文档的 pushState 历史也在
 * WebView 的后退列表里，退回去一样触发 popstate），没有就关掉浏览器——和系统返回键同一条规则。
 *
 * 这个接口对浏览器里打开的任何网页都可见，所以只给「退几步」这一个能力，不传回任何数据。
 * `@JavascriptInterface` 跑在 JS 线程上，要 post 回主线程再碰 WebView 和 Compose 状态。
 */
internal class WebBackBridge(
    private val web: WebView,
    private val navigateBack: (Int) -> Unit,
) {
    @JavascriptInterface
    fun back(steps: Int) {
        val n = steps.coerceIn(1, MAX_STEPS)
        web.post { navigateBack(n) }
    }

    companion object {
        const val NAME = "XjtuToolboxBack"
        private const val MAX_STEPS = 50

        /** 每页加载完挂一次；同一文档里重复执行不会重复包装。 */
        const val HOOK_JS = """(function(){var b=window.XjtuToolboxBack,h=window.history;
if(!b||!h||h.__xtbBack)return;h.__xtbBack=true;var go=h.go.bind(h);
h.back=function(){b.back(1);};
h.go=function(n){n=Number(n)||0;if(n<0)b.back(-n);else go(n);};})()"""
    }
}

/**
 * 登录链上的一跳：统一认证、开放平台 OAuth、各站自己的 CAS / OAuth 入口和带一次性凭据的回调。
 * 后退跳过它们：退到带 `ticket` / `code` 的回调上会把用过的凭据再交一次，站点只会报错。
 */
internal fun isAuthHop(url: String): Boolean {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
    val host = uri.host?.lowercase().orEmpty()
    val params = uri.rawQuery.orEmpty().split('&').map { it.substringBefore('=') }
    return host == "login.xjtu.edu.cn" || host == "cas.xjtu.edu.cn" ||
        "ticket" in params || ("code" in params && "state" in params) ||
        AUTH_PATH.containsMatchIn(uri.rawPath.orEmpty().lowercase())
}

/** `/cas/login`、`/openplatform/oauth/`、`xjtuCASLogin`、`OAuthPage`、`cas-entrance.jsp`、`/web/cas/` 这类路径。 */
private val AUTH_PATH = Regex("""login|oauth|/cas([/_.-]|$)|/sso([/_.-]|$)""")

/**
 * 网页要拉起别的 App（`intent://`、`weixin://`、`alipays://` 这类支付或登录回调）。
 * `intent://` 按 Intent URI 解析，没装对应 App 时退回它给的 `browser_fallback_url`；
 * 只放行可浏览的隐式 Intent，网页不能借此指定组件拉起本机任意页面。
 */
private fun openExternalScheme(
    context: android.content.Context,
    url: String,
    web: WebView?,
    userGesture: Boolean,
    allowedOrigins: List<String> = emptyList(),
    allowSubdomains: Boolean = false,
    /** 真要把回退地址加载进主页面之前调（用于作废等补新的那次导航）：拉起外部 App 成功时不调。 */
    onLoadFallback: () -> Unit = {},
) {
    dispatchExternalScheme(
        url = url,
        userGesture = userGesture,
        startActivity = { context.startActivity(it) },
        loadFallback = web?.let { target ->
            { fallback ->
                // 回退页要占用主页面：先作废等补新的那次校内导航，否则它跑完会把回退页盖掉
                onLoadFallback()
                target.loadUrl(fallback)
            }
        },
        isFallbackAllowed = { isOriginAllowed(it, allowedOrigins, allowSubdomains) },
        onNoApp = { com.xjtu.toolbox.platform.showBriefMessage("没有可以打开这个链接的应用") },
    )
}

internal fun dispatchExternalScheme(
    url: String,
    userGesture: Boolean,
    startActivity: (Intent) -> Unit,
    loadFallback: ((String) -> Unit)? = null,
    isFallbackAllowed: (String) -> Boolean = { true },
    onNoApp: () -> Unit = {},
) {
    val intent = runCatching {
        if (url.startsWith("intent:", ignoreCase = true)) {
            Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        } else {
            Intent(Intent.ACTION_VIEW, Uri.parse(url))
        }
    }.getOrNull() ?: return
    intent.addCategory(Intent.CATEGORY_BROWSABLE)
    intent.component = null
    intent.selector = null
    try {
        startActivity(intent)
    } catch (_: android.content.ActivityNotFoundException) {
        val fallback = intent.getStringExtra("browser_fallback_url")
        if (loadFallback != null && fallback != null &&
            (fallback.startsWith("https://", ignoreCase = true) || fallback.startsWith("http://", ignoreCase = true)) &&
            isFallbackAllowed(fallback)
        ) {
            loadFallback(fallback)
        } else if (userGesture) {
            onNoApp()
        }
    } catch (_: Exception) {
    }
}

/** 顶栏第二行显示的域名：WebVPN 代理地址换回原站域名，去掉 www.。 */
private fun displayHost(url: String): String {
    val real = shareableUrl(url, WebVpnUtil)
    return runCatching { URI(real).host.orEmpty() }.getOrDefault("").removePrefix("www.")
}

/**
 * 把网页的 `<input type="file" accept=... multiple>` 折成系统选择器认得的 intent。
 *
 * `accept` 里既有 MIME（`application/pdf`）也有扩展名（`.pdf`），思源学堂的作业提交页就是混着写的。
 * 扩展名原样塞进 `EXTRA_MIME_TYPES` 会让选择器一个文件都不显示，所以统一折成 MIME；
 * 折不出来就退回不限类型——让用户至少能选到，比点了没反应好。
 */
internal fun webFileChooserIntent(params: WebChromeClient.FileChooserParams?): android.content.Intent {
    val mimes = acceptTypesToMimeTypes(params?.acceptTypes)
    return android.content.Intent(android.content.Intent.ACTION_GET_CONTENT).apply {
        addCategory(android.content.Intent.CATEGORY_OPENABLE)
        // 只有一个类型时用 type，多个类型用 type=*/* + EXTRA_MIME_TYPES，系统文件选择器认这套
        type = if (mimes.size == 1) mimes[0] else "*/*"
        if (mimes.size > 1) putExtra(android.content.Intent.EXTRA_MIME_TYPES, mimes)
        if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
            putExtra(android.content.Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
    }
}

/**
 * `accept` 属性 → 一组 MIME；空或通配符一律当「不限类型」。
 *
 * [mimeOfExtension] 默认走 [MimeTypeMap]；留成参数是为了单测能在纯 JVM 上验折算规则
 * （`MimeTypeMap` 在单元测试里拿不到真实现）。
 */
internal fun acceptTypesToMimeTypes(
    acceptTypes: Array<String>?,
    mimeOfExtension: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) },
): Array<String> {
    if (acceptTypes.isNullOrEmpty()) return arrayOf("*/*")
    val mimes = linkedSetOf<String>()
    for (raw in acceptTypes) {
        val type = raw.trim().lowercase()
        when {
            type.isEmpty() -> Unit
            type == "*/*" || type == "*" -> return arrayOf("*/*")
            // `image/*` 这类通配 MIME 系统选择器直接认，原样留着
            type.contains('/') -> mimes += type
            // 扩展名：`.pdf` → `application/pdf`
            type.startsWith(".") ->
                mimeOfExtension(type.substring(1))?.let { mimes += it }
        }
    }
    return if (mimes.isEmpty()) arrayOf("*/*") else mimes.toTypedArray()
}


private val HTTP_SCHEME_PREFIX = Regex("^https?://", RegexOption.IGNORE_CASE)

/**
 * 把地址栏 / 路由里的地址规范成 WebView 能直接加载的形式。
 *
 * 方案名大小写不敏感（`HTTPS://jwxt.xjtu.edu.cn/x` 也是合法网址，okhttp 校验时按小写 scheme 放行）：
 * 这里只把方案名规范成小写，路径、查询串、锚点原样保留——否则会被当成「缺方案的域名」再拼一层 `https://`。
 */
internal fun normalizeUrl(input: String): String {
    val trimmed = input.trim()
    val scheme = HTTP_SCHEME_PREFIX.find(trimmed)
    if (scheme != null) {
        return trimmed.substring(0, scheme.value.length).lowercase() + trimmed.substring(scheme.value.length)
    }
    if (trimmed.contains(".") && !trimmed.contains(" ")) return "https://$trimmed"
    return "https://www.bing.com/search?q=${java.net.URLEncoder.encode(trimmed, "UTF-8")}"
}

private fun hostOf(url: String): String? =
    runCatching { URI(normalizeUrl(url)).host?.lowercase() }
        .getOrNull()
        ?.takeIf { it.isNotBlank() }

/**
 * 把当前网页分享出去：纯文字，第一行网页标题，第二行链接。
 *
 * 分享 WebVPN 代理出来的地址时换回原始地址：`webvpn.xjtu.edu.cn/https/7772…` 这种链接
 * 对方没有网关会话打不开，也看不出是哪个网站。原始地址在校外打不开，至少看得懂。
 * 标题是 WebView 还没拿到时的占位「浏览器」，或者就是网址本身时，只发链接。
 */
internal fun shareWebPage(context: android.content.Context, title: String, url: String) {
    val link = shareableUrl(url, WebVpnUtil)
    val cleanTitle = title.trim().takeIf { it.isNotEmpty() && it != "浏览器" && it != url && it != link }
    val text = if (cleanTitle != null) "$cleanTitle\n$link" else link
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_TEXT, text)
        cleanTitle?.let { putExtra(android.content.Intent.EXTRA_SUBJECT, it) }
    }
    runCatching { context.startActivity(android.content.Intent.createChooser(send, "分享网页")) }
        .onFailure { com.xjtu.toolbox.platform.showBriefMessage("没有可以分享到的应用") }
}

internal fun browserRequiresConfirmedStorage(
    initialUrl: String,
    thenUrl: String = "",
    hasAccountSession: Boolean = false,
): Boolean =
    hasAccountSession || listOf(initialUrl, thenUrl).any { url ->
        listOf(url, shareableUrl(url, WebVpnUtil)).any { target ->
            val host = hostOf(target)
            host == "xjtu.edu.cn" || host?.endsWith(".xjtu.edu.cn") == true
        }
    }

/** 点开后可能要靠统一认证的 TGC 免密进入的校内地址：`xjtu.edu.cn` 及其子域（含 WebVPN 网关地址）。 */
internal fun isCampusWebTarget(url: String): Boolean {
    val host = hostOf(url) ?: return false
    return host == "xjtu.edu.cn" || host.endsWith(".xjtu.edu.cn")
}

/**
 * 从「网站导航」点向校内站点：要先等统一认证补新跑完再加载（#1020）。
 * 外链（GitHub、知网、微信公众号……）跟学校统一认证无关，不能因为点个外链就多等一次补新。
 */
internal fun needsCampusWarmUp(fromUrl: String?, targetUrl: String): Boolean =
    fromUrl != null && isXjtuLinksNavigation(fromUrl) && isCampusWebTarget(targetUrl)

/** 等待补新时保留原始地址，避免换网后无法撤销预先套上的网关地址（#1072）。 */
internal fun browserEntryUrl(raw: String, viaGateway: Boolean, deferred: Boolean): String {
    if (deferred || !viaGateway || raw.isBlank()) return raw
    if (hostOf(raw)?.endsWith(".xjtu.edu.cn") != true) return raw
    return runCatching { campusLoadTarget(raw, viaGateway = true) }.getOrDefault(raw)
}

/**
 * 导航页里点向校内站点时实际要加载的地址：站点当前绑在 WebVPN 后端（「校外全部经 WebVPN」，#1015）时，
 * 校内直连地址换成网关地址——注进去的网关会话与 cookie 才用得上；已经是网关地址或外链原样返回。
 *
 * [viaGateway] 必须取自**加载这一刻**的同一份 backend 快照（[SiteSession.backend] 的 accessMode）：
 * 页面打开后换网会让站点重绑后端，组合期拍下的快照会与实际取 cookie 的那一份对不上。
 */
internal fun campusLoadTarget(url: String, viaGateway: Boolean): String {
    if (!viaGateway || !isCampusWebTarget(url) || WebVpnUtil.isWebVpnUrl(url)) return url
    // 网关自己的页面（登录前页、网关首页）不能再套一层代理，与 #1015 的 throughGateway 同一口径
    if (hostOf(url) == "webvpn.xjtu.edu.cn") return url
    return WebVpnUtil.toVpnUrl(url)
}

/** Sports module launches put session identifiers in the query; downstream actions must not forward them. */
internal fun browserActionUrl(url: String): String {
    val shareable = shareableUrl(url, WebVpnUtil)
    val parsed = shareable.toHttpUrlOrNull() ?: return shareable
    if (parsed.host != "tyxylp.xjtu.edu.cn" ||
        (!parsed.encodedPath.startsWith("/bdlp_h5_fitness_test/") && !parsed.encodedPath.startsWith("/v3/index.php/"))) {
        return shareable
    }
    val secrets = setOf("timestamp", "nonce", "uid", "card_id", "login_type", "school_id", "student_num", "user_type", "token", "sign")
    val builder = parsed.newBuilder()
    secrets.forEach { key -> builder.removeAllQueryParameters(key) }
    val fragment = parsed.encodedFragment
    if (fragment != null && '?' in fragment) {
        builder.encodedFragment(fragment.substringBefore('?'))
    }
    return builder.build().toString()
}

/** 读当前页显示的文字。多取一些留给 [com.xjtu.toolbox.agent.AgentForward.webPage] 判断是否截断。 */
private const val PAGE_TEXT_JS = "document.body ? document.body.innerText.slice(0, 20000) : ''"

/** [url] 的主机是否在 [origins] 里（[allowSubdomains] 时连子域一起算）。 */
private fun isOriginAllowed(url: String, origins: List<String>, allowSubdomains: Boolean): Boolean {
    if (origins.isEmpty()) return true
    val host = hostOf(url)?.lowercase() ?: return false
    return origins.any { origin ->
        val originHost = hostOf(origin)?.lowercase()
        originHost != null && (host == originHost || (allowSubdomains && host.endsWith(".$originHost")))
    }
}

internal fun browserLocationOriginAllowed(
    origin: String, pageUrl: String?, origins: List<String>, allowSubdomains: Boolean,
): Boolean {
    val request = origin.toHttpUrlOrNull() ?: return false
    val page = pageUrl?.toHttpUrlOrNull() ?: return false
    if (request.scheme != page.scheme || request.host != page.host || request.port != page.port) return false
    return origins.any { entry ->
        val allowed = entry.toHttpUrlOrNull() ?: return@any false
        request.scheme == allowed.scheme && request.port == allowed.port &&
            (request.host == allowed.host || allowSubdomains && request.host.endsWith(".${allowed.host}"))
    }
}

/**
 * 把内置浏览器这一页报给小岱：标题、链接、页面上看得见的文字，点小岱球时再附一张截图。
 *
 * 隐私：链接去掉查询串和锚点（ticket、token 常在那儿）；登录 / 认证页、页面上有密码框时只报标题和域名，
 * 不读正文也不截图；正文用 innerText，不含输入框里填的东西。截图只进输入框的待发图片，用户看过才发。
 */
@Composable
private fun PidaiBrowserReport(web: WebView?, url: () -> String, title: () -> String) {
    var text by remember { mutableStateOf("") }
    var sensitive by remember { mutableStateOf(false) }
    val visible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    // 页面会自己变（单页应用、下拉加载）：显示着的时候隔几秒重读一次
    LaunchedEffect(web) {
        val view = web ?: return@LaunchedEffect
        while (true) {
            if (visible.value) {
                view.evaluateJavascript(PIDAI_PAGE_JS) { raw ->
                    val obj = runCatching { com.xjtu.toolbox.util.AppJson.parseToJsonElement(
                        com.xjtu.toolbox.util.AppJson.parseToJsonElement(raw).jsonPrimitive.content,
                    ).jsonObject }.getOrNull() ?: return@evaluateJavascript
                    text = obj["t"]?.jsonPrimitive?.content.orEmpty()
                    sensitive = obj["pw"]?.jsonPrimitive?.content == "true"
                }
            }
            // 正文常常晚于标题加载：读得勤一点，点球那一刻拿到的才是眼前这页
            kotlinx.coroutines.delay(1500)
        }
    }
    com.xjtu.toolbox.ui.components.ReportToPidai(
        title = "内置浏览器",
        hint = "要我帮你总结这一页吗？",
        screenshotAllowed = { !sensitive && !isAuthHop(url()) },
    ) {
        val link = shareableUrl(url(), WebVpnUtil).substringBefore('#').substringBefore('?')
        buildString {
            append("网页标题：${title()}\n链接：$link\n")
            if (sensitive || isAuthHop(url())) append("这是登录或认证页面，正文没有读取。")
            else if (text.isNotBlank()) append("页面上显示的文字（节选）：\n").append(text.take(3000))
        }
    }
}

/** 页面可见文字（前 4000 字）+ 页面上有没有密码框。返回 JSON 字符串。 */
private const val PIDAI_PAGE_JS = "JSON.stringify({t: document.body ? document.body.innerText.slice(0, 4000) : '', " +
    "pw: !!document.querySelector('input[type=password]')})"

private const val DEMO_WEB_PROFILE = "demo-plugin"
