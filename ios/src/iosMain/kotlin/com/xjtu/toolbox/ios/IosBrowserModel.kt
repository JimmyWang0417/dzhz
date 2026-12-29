package com.xjtu.toolbox.ios

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.VenueBrowserLinks
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserDocument
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.browserActionUrl
import com.xjtu.toolbox.browser.browserBackSteps
import com.xjtu.toolbox.browser.browserDialNumber
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.browser.browserIntentFallback
import com.xjtu.toolbox.browser.browserPublicActionUrl
import com.xjtu.toolbox.browser.directoryCampusLink
import com.xjtu.toolbox.browser.isBrowserAuthHop
import com.xjtu.toolbox.browser.isBrowserOneShotDownload
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.browser.shareableUrl
import com.xjtu.toolbox.campus.browserCookies
import com.xjtu.toolbox.campus.browserUsesGateway
import com.xjtu.toolbox.campus.iosWebVpn
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.webvpn.BrowserContinuation
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import platform.CoreGraphics.CGRectMake
import platform.Foundation.HTTPMethod
import platform.Foundation.NSError
import platform.Foundation.NSURLErrorAppTransportSecurityRequiresSecureConnection
import platform.Foundation.NSURLErrorCancelled
import platform.Foundation.NSURLErrorClientCertificateRequired
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorNotConnectedToInternet
import platform.Foundation.NSURLErrorSecureConnectionFailed
import platform.Foundation.NSURLRequest
import platform.UIKit.UIApplication
import platform.UIKit.UIColor
import platform.UIKit.UIUserInterfaceStyle
import platform.WebKit.WKBackForwardListItem
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationTypeBackForward
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 网页打不开时盖在上面的提示。[safari]、[webVpn] 不为 null 时给对应的按钮。 */
internal class IosBrowserFailure(
    val message: String,
    val safari: String? = null,
    val webVpn: String? = null,
    /** 账号已经换了的网页不能再加载，不给「重试」。 */
    val retryable: Boolean = true,
)

/** 支付、登录要拉起的 App：网页脚本直接跳也放行，其余的要用户确认。 */
private val APP_SCHEMES = setOf("weixin", "alipay", "alipays", "upwapi", "uppaywallet", "mailto")

/** 网页不该碰的：装企业应用、读本机文件、跳回本 App 自己。 */
private val REFUSED_SCHEMES = setOf("itms-services", "file", "javascript", "xjtu")

private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")

private val BLOCKED_LINK: String get() = IosStrings.current.browserBlockedLink

/**
 * 一个打开着的网页。跟着页面栈走，不跟着界面走：从网页打开别的页再回来，网页还是原来的样子。
 * 全部在主线程用。
 */
@Stable
internal class IosBrowserModel(
    private val workspace: IosWorkspace,
    private val route: AppRoute.Browser,
    val faceCheckIn: Boolean = false,
) : ViewModel() {
    private val startUrl = normalize(route.url)
    private val document = BrowserDocument(startUrl)

    val url: String get() = document.actionLocation
    val title: String get() = document.title

    /** 教学组件使用宿主给出的导航范围，未指定时保留通用网页行为。 */
    var pageFilter: ((String) -> Boolean)? = null

    /** 加载完是 null。 */
    var progress by mutableStateOf<Float?>(0f)
        private set
    var failure by mutableStateOf<IosBrowserFailure?>(null)
        private set

    /** 正在取登录态，网页还没开始加载。 */
    var preparing by mutableStateOf(false)
        private set
    var downloading by mutableStateOf(false)
        private set

    /** 至少显示过一个网页。 */
    var shown by mutableStateOf(false)
        private set
    var desktop by mutableStateOf(BrowserPreferences.desktopByDefault(startUrl, iosWebVpn))
        private set
    private var siteDark by mutableStateOf(BrowserPreferences.enabled(startUrl))
    private var darkTheme by mutableStateOf(false)

    /** 这个网站此刻用不用深色；浅色主题、登录页是 null，菜单里不出现这一项。 */
    val darkChoice: Boolean?
        get() = if (IosBrowserScripts.darkAvailable) BrowserPreferences.darkChoice(url, darkTheme, siteDark) else null

    val inWebVpn: Boolean get() = iosWebVpn.fromVpnUrl(url) != null
    val canUseWebVpn: Boolean get() = !inWebVpn && webVpnFor(url) != null

    /** 网页自己要关闭，或已经退到头了。界面不在时什么都不做。 */
    var onClose: () -> Unit = {}

    val dialogs = IosWebDialogs()
    val downloads = IosBrowserDownloads(this)
    private val navigation = IosBrowserNavigation(this)
    private val panels = IosBrowserPanels(this)

    val webView: WKWebView = WKWebView(
        frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
        configuration = WKWebViewConfiguration().apply {
            websiteDataStore = IosBrowserData.storeFor(workspace.accountId)
            allowsInlineMediaPlayback = true
        },
    ).apply {
        // 统一认证的登录态绑定 UA，换一个就被当成没登录
        customUserAgent = APP_UA
        // 左边缘侧滑只由 Compose 的 BackHandler 处理：先退网页历史，再退页面。两套都开会一次退两步
        allowsBackForwardNavigationGestures = false
        // 深浅由 App 主题和每个网站的选择决定，不让网页自己再跟一遍系统
        overrideUserInterfaceStyle = UIUserInterfaceStyle.UIUserInterfaceStyleLight
        navigationDelegate = navigation
        UIDelegate = panels
    }

    private val cookies = webView.configuration.websiteDataStore.httpCookieStore
    private val events = IosBrowserEvents()
    private var closed = false
    private var entering: Job? = null
    private var turn = 0
    private var continuation = BrowserContinuation("") { false }
    private var gatewayLogin = false
    private var mainFrameGet = false

    /** 新网页还没提交，这时读到的地址和标题说不准是哪一页的。 */
    private var provisional = false

    /** 正在加载的主框架地址，重试用。 */
    private var requested = ""

    /** 自动换成 HTTPS 的那一跳：换之前的地址，加载失败时要照它提示。 */
    private var upgradedFrom: String? = null
    private val upgradedHosts = mutableSetOf<String>()

    /** 刚发起的加载就是换成 HTTPS 的那一跳。用标记认，不比网址：WebKit 会给网址补斜杠、改转义。 */
    private var upgrading = false

    init {
        IosBrowserData.opened(this)
        if (!faceCheckIn) {
            webView.configuration.userContentController.addScriptMessageHandler(IosBrowserBackHandler(this), IosBrowserScripts.BACK_HANDLER)
            installScripts()
        }
        enter(startUrl, route.then, route.external)
    }

    // ── 打开网页 ──────────────────────────────

    /** 先装登录态再加载。[explicit]：地址是来源处选定的，不替它改走 WebVPN（只有校内能直连的站点除外）。 */
    private fun enter(raw: String, then: String, explicit: Boolean) {
        entering?.cancel()
        failure = null
        if (browserHost(raw).isEmpty()) {
            progress = null
            failure = IosBrowserFailure(IosStrings.current.browserInvalidUrl)
            return
        }
        val session = workspace.session
        val destination = BrowserDestination(raw, then)
        val site = destination.site
        val campusOnly = site == LoginType.LIBRARY || site == LoginType.VENUE
        val viaGateway = !faceCheckIn && session != null &&
            (VenueBrowserLinks.isOrder(raw, then) || ((!explicit || campusOnly) && session.browserUsesGateway(site)))
        val resolved = runCatching { destination.resolve(viaGateway, iosWebVpn) }.getOrNull()?.takeIf { it.url.isNotEmpty() }
        if (resolved == null) {
            progress = null
            failure = IosBrowserFailure(BrowserDestination.CONVERSION_ERROR)
            return
        }
        // 登录态只给 HTTPS 地址，所以要在取之前换；等加载时再换就带不上了
        val upgrade = canUpgrade(resolved.url) && isSchoolHost(browserHost(resolved.url))
        val address = if (upgrade) secured(resolved.url) else resolved.url
        val mine = ++turn
        progress = 0f
        preparing = true
        entering = viewModelScope.launch {
            try {
                // 演示账号没有会话，一条 Cookie 都不装
                val login = session?.browserCookies(address, resolved.then).orEmpty()
                if (closed || !workspace.isCurrent()) return@launch
                cookies.install(login)
                if (closed || !workspace.isCurrent()) return@launch
                continuation = BrowserContinuation(resolved.then, resolved::canContinue)
                gatewayLogin = session != null && BrowserPreferences.allowsGatewayLogin(address, restricted = false)
                upgradedHosts.clear()
                if (upgrade) loadUpgraded(resolved.url) else load(address)
            } finally {
                if (mine == turn) preparing = false
            }
        }
    }

    private fun load(address: String) {
        val target = browserUrl(address)
        if (target == null) {
            progress = null
            failure = IosBrowserFailure(IosStrings.current.browserInvalidUrl)
            return
        }
        requested = address
        upgrading = false
        progress = 0f
        webView.loadRequest(NSURLRequest.requestWithURL(target))
    }

    /** 换成 HTTPS 加载，失败时照原来的明文地址提示。 */
    private fun loadUpgraded(plain: String) {
        upgradedHosts += browserHost(plain)
        load(secured(plain))
        upgrading = true
        upgradedFrom = plain
    }

    /** 网页要开新窗口。 */
    fun openHere(request: NSURLRequest) {
        if (faceCheckIn) return
        val target = request.URL?.absoluteString.orEmpty()
        when {
            closed || browserHost(target).isEmpty() || pageFilter?.invoke(target) == false -> Unit
            directoryCampusLink(url, target) != null -> enter(target, then = "", explicit = false)
            else -> webView.loadRequest(request)
        }
    }

    // ── WebKit 回调 ──────────────────────────────

    fun decide(action: WKNavigationAction): WKNavigationActionPolicy {
        val cancel = WKNavigationActionPolicy.WKNavigationActionPolicyCancel
        val allow = WKNavigationActionPolicy.WKNavigationActionPolicyAllow
        if (closed || !workspace.isCurrent()) return cancel
        val target = action.request.URL?.absoluteString ?: return cancel
        if (faceCheckIn && (!faceNavigationAllowed(target) || action.targetFrame == null ||
                action.shouldPerformDownload || isBrowserOneShotDownload(target))) {
            if (action.targetFrame?.mainFrame != false) {
                stopFaceCamera()
                progress = null
                failure = IosBrowserFailure(IosStrings.current.browserFaceOnlyCampus)
            }
            return cancel
        }
        val tapped = action.navigationType == WKNavigationTypeLinkActivated
        // 验证码换来的附件地址只能请求一次，必须由下载来请求，不能先当网页打开
        if (action.shouldPerformDownload || isBrowserOneShotDownload(target)) {
            return WKNavigationActionPolicy.WKNavigationActionPolicyDownload
        }
        val scheme = target.substringBefore(':').lowercase()
        if (pageFilter != null && (action.targetFrame?.mainFrame != false || scheme !in setOf("about", "data", "blob", "https")) &&
            pageFilter?.invoke(target) == false) {
            if (action.targetFrame?.mainFrame == true && !shown) {
                progress = null
                failure = IosBrowserFailure(IosStrings.current.browserClassroomOnlyCampus)
            } else if (tapped) {
                showBriefMessage(BLOCKED_LINK)
            }
            return cancel
        }
        if (scheme != "http" && scheme != "https") {
            if (scheme == "about" || scheme == "blob" || scheme == "data") return allow
            openApp(scheme, target, tapped, action.sourceFrame.mainFrame)
            return cancel
        }
        // 没有目标框架的是要开新窗口，放行后由 openHere 接手
        val frame = action.targetFrame ?: return allow
        if (!frame.mainFrame) return allow

        if (tapped && directoryCampusLink(url, target) != null) {
            // 从「网站导航」点进校内网站：先补好登录态，由 App 重新发起
            enter(target, then = "", explicit = false)
            return cancel
        }
        if (action.navigationType == WKNavigationTypeBackForward && isBrowserAuthHop(target) && goesBack(target)) {
            // 网页脚本退到登录中转页会马上又被送回来，直接跳过它们
            if (!back(1)) onClose()
            return cancel
        }
        val get = action.request.HTTPMethod.let { it == null || it.equals("GET", ignoreCase = true) }
        if (scheme == "http" && !iosCleartextAllowed(browserHost(target))) {
            refuseCleartext(target, get)
            return cancel
        }
        if (upgrading) upgrading = false else upgradedFrom = null
        mainFrameGet = get
        requested = target
        return allow
    }

    private var faceVisible = false
    private var faceCameraRequested = false

    fun faceResponseBlocked() {
        if (closed || !faceCheckIn) return
        stopFaceCamera()
        progress = null
        failure = IosBrowserFailure(IosStrings.current.browserFaceContentBlocked)
    }

    fun markFaceCameraRequest() {
        faceCameraRequested = true
    }

    private fun stopFaceCamera() {
        if (!faceCameraRequested) return
        faceCameraRequested = false
        webView.setCameraCaptureState(platform.WebKit.WKMediaCaptureState.WKMediaCaptureStateNone, null)
    }

    fun faceVisibility(visible: Boolean) {
        faceVisible = visible
        if (faceCheckIn && !visible && !closed) stopFaceCamera()
    }

    fun canRequestFaceCamera(): Boolean = faceCheckIn && faceVisible && !closed && workspace.isCurrent() &&
        !provisional && shown && failure == null && faceStudentPage(webView.URL?.absoluteString)

    fun started() {
        stopFaceCamera()
        provisional = true
        failure = null
        if (progress == null) progress = 0f
    }

    fun committed() {
        val page = webView.URL?.absoluteString ?: return
        provisional = false
        shown = true
        upgradedFrom = null
        upgradedHosts.clear()
        document.navigate(page)
        continuation.start(page)
        siteDark = BrowserPreferences.enabled(page)
        paintBackground()
        BrowserPreferences.pageHint(browserHost(page))?.let(::showBriefMessage)
    }

    fun finished() {
        val page = webView.URL?.absoluteString ?: return
        progress = null
        document.receiveTitle(webView.title)
        if (desktop && !isBrowserAuthHop(page)) webView.evaluateJavaScript(IosBrowserScripts.DESKTOP, completionHandler = null)
        // 单页应用加载途中会自己换地址，按最后的地址算
        if (!continuation.isLoadingDocument(page)) continuation.start(page)
        continuation.finish(page, allowGatewayLogin = mainFrameGet && gatewayLogin)?.let { load(it) }
    }

    fun failed(error: NSError) {
        // 被新的一次加载顶掉，不是失败；这时新的那次可能已经开始，状态归它
        if (error.domain == NSURLErrorDomain && error.code == NSURLErrorCancelled) return
        val committed = !provisional
        provisional = false
        progress = null
        // 102 转成了下载或被我们拦下，204 交给播放器放了
        if (error.domain == "WebKitErrorDomain" && (error.code == 102L || error.code == 204L)) return
        if (committed) continuation.fail(url)
        val plain = upgradedFrom
        upgradedFrom = null
        failure = when {
            plain != null -> cleartextFailure(plain)
            error.code == NSURLErrorAppTransportSecurityRequiresSecureConnection -> cleartextFailure(requested)
            error.code in NSURLErrorClientCertificateRequired..NSURLErrorSecureConnectionFailed ->
                IosBrowserFailure(IosStrings.current.browserCertFailed)
            error.code == NSURLErrorNotConnectedToInternet -> IosBrowserFailure(IosStrings.current.browserNoNetwork)
            else -> IosBrowserFailure(IosStrings.current.browserLoadFailed, webVpn = webVpnFor(requested))
        }
    }

    fun crashed() {
        progress = null
        failure = IosBrowserFailure(IosStrings.current.browserCrashed)
    }

    fun downloadStarted() {
        progress = null
        downloading = true
    }

    /** [path] 是下好的文件，没下成是 null。整个页面只为这次下载打开的，完了就关掉。 */
    fun downloadEnded(path: String?) {
        downloading = false
        if (closed) return
        viewModelScope.launch {
            if (path != null && !shareIosFile(path)) showFailure(IosStrings.current.commonSystemSharePanelFailed)
            if (!shown) onClose()
        }
    }

    /** 仅在页面可见时订阅。切换会话或退出时同步停止监听。 */
    suspend fun monitor() {
        if (closed) return
        val observation = IosEntry.observeBrowser?.invoke(webView, events)
        try {
            events.monitor(observed = observation != null) {
                sync()
                progress != null
            }
        } finally {
            observation?.cancel()
        }
    }

    /** 只允许已提交的文档更新站内历史，仍由 BrowserDocument 校验来源。 */
    private fun sync() {
        if (closed || preparing) return
        // pushState / replaceState 不触发新文档回调，地址离开学生页时也必须停止已有视频轨道。
        if (faceCameraRequested && !faceStudentPage(webView.URL?.absoluteString)) stopFaceCamera()
        if (webView.loading) {
            progress = webView.estimatedProgress.toFloat()
        } else {
            provisional = false
            progress = null
        }
        if (provisional || !shown || failure != null) return
        webView.URL?.absoluteString?.let(document::history)
        document.receiveTitle(webView.title)
    }

    // ── 明文网页 ──────────────────────────────

    /**
     * 系统不许打开明文网页。学校多数网站其实支持 HTTPS，只是链接写成了 http，所以先换成 HTTPS 试一次；
     * 换不了、换了打不开的再提示。
     */
    private fun refuseCleartext(target: String, get: Boolean) {
        val host = browserHost(target)
        if (get && canUpgrade(target) && host !in upgradedHosts) {
            loadUpgraded(target)
            return
        }
        val problem = cleartextFailure(target)
        progress = null
        if (!shown) {
            failure = problem
            return
        }
        dialogs.show(
            title = IosStrings.current.browserCannotOpenTitle,
            message = problem.message,
            choices = listOfNotNull(
                IosWebChoice(IosStrings.current.commonCancel, cancel = true),
                problem.webVpn?.let { address -> IosWebChoice(IosStrings.current.browserOpenInWebvpn) { openInWebVpn(address) } },
                problem.safari?.let { address -> IosWebChoice(IosStrings.current.browserOpenInSafari) { openInSafari(address) } },
            ),
        )
    }

    private fun cleartextFailure(target: String) = IosBrowserFailure(
        message = IosStrings.current.browserHttpBlocked,
        safari = publicLink(target),
        webVpn = webVpnFor(target),
    )

    private fun secured(target: String) = "https" + target.substring("http".length)

    /** 系统不放行的明文地址能不能换成 HTTPS。写了端口的不行：那个端口上跑的就是明文服务。 */
    private fun canUpgrade(target: String): Boolean =
        target.startsWith("http://", ignoreCase = true) && !iosCleartextAllowed(browserHost(target)) &&
            ':' !in target.substringAfter("://").takeWhile { it !in "/?#" }

    // ── 交给别的 App ──────────────────────────────

    private fun openApp(scheme: String, target: String, tapped: Boolean, mainFrame: Boolean) {
        when {
            scheme == "tel" || scheme == "intent" -> {
                val source = document.gesturePage(currentActionPage(), tapped, mainFrame)
                if (source == null) {
                    showBriefMessage(BLOCKED_LINK)
                } else if (scheme == "tel") {
                    browserDialNumber(source, target)?.let { openExternal("tel:$it") } ?: showBriefMessage(BLOCKED_LINK)
                } else {
                    browserIntentFallback(source, target)?.let { load(it) } ?: showBriefMessage(BLOCKED_LINK)
                }
            }
            scheme in APP_SCHEMES -> openExternal(target)
            scheme in REFUSED_SCHEMES -> if (tapped) showBriefMessage(BLOCKED_LINK)
            // 不认识的只在用户点了链接时问一句，脚本自己跳的不理
            tapped -> dialogs.show(
                title = IosStrings.current.browserOpenExternalTitle,
                message = IosStrings.current.browserOpenExternalMessage,
                choices = listOf(IosWebChoice(IosStrings.current.commonCancel, cancel = true), IosWebChoice(IosStrings.current.commonOpen) { openExternal(target) }),
            )
        }
    }

    private fun openExternal(address: String) {
        val target = browserUrl(address) ?: return
        UIApplication.sharedApplication.openURL(target, emptyMap<Any?, Any?>()) { opened ->
            if (!opened) showBriefMessage(IosStrings.current.browserNoHandlerApp)
        }
    }

    // ── 工具栏 ──────────────────────────────

    /** 退 [steps] 步，默认跳过登录中转页；前面没有网页时返回 false，由调用方关掉浏览器。 */
    fun back(steps: Int = 1): Boolean {
        if (closed) return false
        val history = webView.backForwardList
        val pages = history.backList.filterIsInstance<WKBackForwardListItem>()
        val count = browserBackSteps(pages.size, steps) { pages.getOrNull(it)?.URL?.absoluteString } ?: return false
        val item = pages.getOrNull(pages.size - count) ?: return false
        failure = null
        webView.goToBackForwardListItem(item)
        return true
    }

    private fun goesBack(target: String): Boolean =
        webView.backForwardList.backList.filterIsInstance<WKBackForwardListItem>().any { it.URL.absoluteString == target }

    fun refresh() {
        if (closed || preparing) return
        if (faceCheckIn && failure != null) return enter(startUrl, "", explicit = true)
        val failed = failure != null
        failure = null
        when {
            // 带一次性票据的地址再请求一遍只会报错，从头走
            !shown || (failed && isBrowserAuthHop(requested)) -> enter(startUrl, route.then, route.external)
            failed && requested.isNotEmpty() -> load(requested)
            else -> webView.reload()
        }
    }

    fun toggleDesktop() {
        desktop = !desktop
        // 切回手机版要重载才能拿回网页原来的宽度
        if (desktop) webView.evaluateJavaScript(IosBrowserScripts.DESKTOP, completionHandler = null) else refresh()
    }

    fun toggleDark() {
        val current = currentActionPage() ?: return
        if (darkChoice == null) return
        BrowserPreferences.setEnabled(current, !siteDark)
        siteDark = BrowserPreferences.enabled(current)
        applyDark()
    }

    fun useTheme(dark: Boolean) {
        if (darkTheme == dark) return
        darkTheme = dark
        applyDark()
    }

    private fun currentActionPage(): String? = document.actionPage(
        webView.URL?.absoluteString,
        committed = !closed && workspace.isCurrent() && shown && !preparing && !provisional && failure == null,
    )

    fun openInWebVpn(address: String? = currentActionPage()?.let(::webVpnFor)) {
        if (address != null && !closed && workspace.isCurrent()) enter(address, then = "", explicit = true)
    }

    fun currentPublicLink(): String? {
        val current = currentActionPage() ?: return null
        document.receiveTitle(webView.title)
        return publicLink(current)
    }

    /** 能交给别处的地址：换回原站，去掉登录参数；登录页、带凭据的一律不给。 */
    private fun publicLink(address: String): String? {
        browserPublicActionUrl(address, iosWebVpn)?.let { return it }
        // 规则只认 https；明文地址换成 https 过一遍规则，没问题再按原样给
        val original = shareableUrl(address, iosWebVpn)
        if (!original.startsWith("http://", ignoreCase = true)) return null
        return browserPublicActionUrl(secured(original))?.let { browserActionUrl(address, iosWebVpn) }
    }

    fun shareTitle(link: String): String = document.shareTitle(link)

    private fun webVpnFor(address: String): String? {
        if (workspace.session == null) return null
        val host = browserHost(address)
        if (!isSchoolHost(host) || !BrowserPreferences.isCampusHost(host, includeRoot = false) || isBrowserAuthHop(address)) return null
        if (iosWebVpn.fromVpnUrl(address) != null || host == "webvpn.xjtu.edu.cn") return null
        return runCatching { iosWebVpn.toVpnUrl(address) }.getOrNull()
    }

    // ── 深色 ──────────────────────────────

    private fun installScripts() {
        val controller = webView.configuration.userContentController
        controller.removeAllUserScripts()
        fun add(source: String, mainFrameOnly: Boolean) = controller.addUserScript(
            WKUserScript(source, WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, mainFrameOnly),
        )
        add(IosBrowserScripts.back, mainFrameOnly = true)
        add(IosBrowserScripts.POST_FORM, mainFrameOnly = false)
        if (darkTheme) IosBrowserScripts.darkEarly()?.let { add(it, mainFrameOnly = false) }
    }

    private fun applyDark() {
        if (closed) return
        installScripts()
        paintBackground()
        if (shown) IosBrowserScripts.dark(darkChoice == true)?.let { webView.evaluateJavaScript(it, completionHandler = null) }
    }

    /** 要变暗的网页先把底色铺深，加载时不白闪。 */
    private fun paintBackground() {
        val dark = darkChoice == true
        webView.opaque = !dark
        webView.backgroundColor = if (dark) {
            UIColor.colorWithRed(0x18 / 255.0, green = 0x1A / 255.0, blue = 0x1B / 255.0, alpha = 1.0)
        } else {
            UIColor.whiteColor
        }
    }

    // ── 收尾 ──────────────────────────────

    /** 换账号、退出：立刻停掉，页面留一句话。 */
    fun revoke() {
        release()
        progress = null
        failure = IosBrowserFailure(IosStrings.current.browserAccountSwitched, retryable = false)
    }

    /** 页面还在栈里但不显示了：别让视频、音频接着放。 */
    fun hidden() {
        onClose = {}
        if (!closed) {
            faceVisibility(false)
            webView.pauseAllMediaPlaybackWithCompletionHandler(null)
        }
    }

    private fun release() {
        if (closed) return
        faceVisibility(false)
        closed = true
        events.close()
        entering?.cancel()
        dialogs.dismissAll()
        downloads.cancelAll()
        webView.stopLoading()
        webView.navigationDelegate = null
        webView.UIDelegate = null
        // 脚本回调是强引用，不摘掉网页和这个对象互相拽着都放不掉
        webView.configuration.userContentController.run {
            removeAllScriptMessageHandlers()
            removeAllUserScripts()
        }
        IosBrowserData.closed(this)
    }

    override fun onCleared() = release()

    private companion object {
        fun normalize(raw: String): String {
            val text = raw.trim()
            val scheme = SCHEME.find(text)?.value
            return when {
                text.isEmpty() -> ""
                // `host:8080/path` 也长得像协议，后面没有 `//` 就当省了 https
                scheme == null || !text.startsWith("$scheme//") -> "https://$text"
                else -> scheme.lowercase() + text.substring(scheme.length)
            }
        }
    }
}
