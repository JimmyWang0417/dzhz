package com.xjtu.toolbox.attendance

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.app.l10n.AppStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.browser.serializeCookieForWebView
import com.xjtu.toolbox.network.PersistentCookieJar
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.WebViewAccountStorage
import com.xjtu.toolbox.util.releaseSafely
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.overlay.RoundDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import okhttp3.Cookie

/** 学校移动端自己走 student-h5 统一认证。只给认证站同步它自己的 TGC，不复制 PC 业务令牌。 */
internal fun faceLoginCookies(cookies: List<Cookie>): List<Cookie> = cookies.filter {
    it.domain in faceLoginHosts && it.name == "TGC" && it.expiresAt > System.currentTimeMillis()
}

/** 认证 Cookie 未写入或回调丢失时不发起首个请求。页面销毁后的回调无效。 */
internal suspend fun awaitFaceCookie(write: ((Boolean) -> Unit) -> Unit): Boolean =
    withTimeoutOrNull(8_000L) {
        suspendCancellableCoroutine<Boolean> { continuation ->
            write { saved -> if (continuation.isActive) continuation.resume(saved) }
        }
    } == true

private suspend fun prepareFaceLogin(site: SiteSession, manager: CookieManager, active: () -> Boolean) {
    val jar = site.client.cookieJar as? PersistentCookieJar ?: return
    for (cookie in faceLoginCookies(faceLoginHosts.flatMap { jar.loadAllForHost(it) })) {
        if (!active()) return
        val saved = awaitFaceCookie { done ->
            manager.setCookie("https://${cookie.domain}${cookie.path}", serializeCookieForWebView(cookie)) { done(it) }
        }
        check(saved)
    }
}

/** 专用路由不接受网址参数。拍摄、活体检测、Wi-Fi 校验和提交均由学校移动端完成。 */
@Composable
internal fun FaceCheckInScreen(site: SiteSession, accountId: String, onBack: () -> Unit) {
    com.xjtu.toolbox.agent.PidaiHideOrb()
    val owner = remember { accountId }
    val epoch = remember { AccountContext.switchEpoch }
    fun active() = !WebViewAccountStorage.isClearing && AccountContext.switchEpoch == epoch &&
        AccountContext.activeAccountId == owner && AccountContext.activeAccountType == AccountType.UNDERGRADUATE

    LaunchedEffect(accountId) { if (accountId != owner) onBack() }
    val source = remember(site, owner) { AppAttendanceSource(site) }
    FaceCheckInContent(source, onBack) { target, close ->
        var attempt by remember { mutableIntStateOf(0) }
        key(attempt) {
            val context = LocalContext.current
            FaceCheckInPage(
                owner, epoch, ::active,
                prepare = { prepareFaceStorage(context, owner) },
                login = { manager, valid -> prepareFaceLogin(site, manager, valid) },
                onRetry = { attempt++ },
                target = target,
                close = close,
            )
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun FaceCheckInPage(
    owner: String,
    epoch: Long,
    active: () -> Boolean,
    prepare: suspend () -> FaceStorage,
    login: suspend (CookieManager, () -> Boolean) -> Unit,
    onRetry: () -> Unit,
    target: FaceCheckInTarget,
    close: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val strings = AppStrings.current
    val common = CommonStrings.current
    var storage by remember { mutableStateOf<FaceStorage?>(null) }
    var cookies by remember { mutableStateOf<CookieManager?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var webProgress by remember { mutableIntStateOf(0) }
    var currentWebView by remember { mutableStateOf<WebView?>(null) }
    var loaded by remember { mutableStateOf<String?>(null) }
    var accountChecked by remember { mutableStateOf(false) }
    val camera = remember {
        FaceCameraRequests {
            loaded?.takeIf {
                (target.web || storage != FaceStorage.SINGLE_ACCOUNT || accountChecked) &&
                    active() && failure == null && lifecycle.currentState == Lifecycle.State.RESUMED &&
                    currentWebView?.isAttachedToWindow == true && currentWebView?.url == it
            }
        }
    }
    fun release(web: WebView) {
        if (currentWebView !== web) return
        camera.cancel()
        currentWebView = null
        cookies = null
        web.releaseSafely()
    }
    var systemResult by remember { mutableStateOf<Boolean?>(null) }
    fun permissionGranted() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    fun finishPermission() {
        val granted = systemResult ?: return
        if (lifecycle.currentState != Lifecycle.State.RESUMED) return
        systemResult = null
        camera.permissionResult(granted && permissionGranted())
        if (!granted) showBriefMessage(strings.faceCheckInCameraDenied)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        systemResult = it
        finishPermission()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (storage != null && !active()) failure = strings.faceCheckInAccountSwitched
        finishPermission()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        camera.cancel()
        // 切到后台时组合可能暂停，不能等下一帧的 onRelease 才关相机。
        if (camera.used) {
            failure = strings.faceCheckInCameraStopped
            currentWebView?.let(::release)
        }
    }
    LaunchedEffect(Unit) {
        try {
            val result = prepare()
            when {
                !active() -> failure = strings.faceCheckInAccountSwitched
                result == FaceStorage.BLOCKED -> {
                    storage = result
                    failure = strings.faceCheckInWebviewAccountUnconfirmed
                }
                else -> storage = result
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            failure = strings.faceCheckInPrepareFailed
        }
    }
    val error = failure
    if (error != null) {
        ErrorState(error, onRetry.takeUnless { storage == FaceStorage.BLOCKED }, Modifier.fillMaxSize())
        return
    }
    val mode = storage
    LaunchedEffect(currentWebView) {
        val web = currentWebView ?: return@LaunchedEffect
        val manager = cookies ?: return@LaunchedEffect
        fun valid() = currentWebView === web && failure == null && active()
        try {
            if (mode?.shareLogin == true && valid()) login(manager, ::valid)
            if (valid()) web.loadUrl(FACE_CHECK_IN_URL)
            else if (currentWebView === web && failure == null) failure = strings.faceCheckInAccountSwitched
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            if (currentWebView === web) failure = strings.faceCheckInPrepareFailed
        }
    }
    if (mode != null) FaceVerificationFrame(
        target = target,
        onClose = close,
        onRetry = onRetry,
        onAccountChecked = if (mode == FaceStorage.SINGLE_ACCOUNT) ({ accountChecked = true }) else null,
        pageUrl = { currentWebView?.url },
        evaluate = { script ->
            val web = currentWebView
            if (web == null || loaded != web.url || !active() ||
                lifecycle.currentState != Lifecycle.State.RESUMED || !faceCameraAllowed("https://$FACE_HOST", web.url)
            ) null else suspendCancellableCoroutine { waiting ->
                web.evaluateJavascript(script) { raw ->
                    if (waiting.isActive) {
                        val valid = currentWebView === web && loaded == web.url && active()
                        waiting.resume(if (valid) raw?.removeSurrounding("\"") else null)
                    }
                }
            }
        },
    ) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    currentWebView = this
                    if (!active()) {
                        failure = strings.faceCheckInAccountSwitched
                        return@apply
                    }
                    val manager = try {
                        bindFaceStorage(this, mode, owner, epoch)
                    } catch (_: Exception) {
                        failure = strings.faceCheckInPrepareFailed
                        return@apply
                    }
                    // 统一认证会话与登录时的移动 UA 绑定。
                    settings.userAgentString = com.xjtu.toolbox.network.APP_UA
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    settings.setGeolocationEnabled(false)
                    manager.setAcceptThirdPartyCookies(this, false)
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(web: WebView, newProgress: Int) { webProgress = newProgress }
                        override fun onPermissionRequest(request: PermissionRequest) = camera.request(request)
                        override fun onPermissionRequestCanceled(request: PermissionRequest) = camera.withdrawn(request)
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(web: WebView, request: WebResourceRequest): WebResourceResponse? {
                            if (active() && (!request.isForMainFrame || faceNavigationAllowed(request.url.toString()))) return null
                            return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), null)
                        }

                        override fun shouldOverrideUrlLoading(web: WebView, request: WebResourceRequest): Boolean {
                            if (!active()) return true
                            if (!request.isForMainFrame) return false
                            if (faceNavigationAllowed(request.url.toString())) {
                                camera.cancel()
                                return false
                            }
                            showBriefMessage(strings.faceCheckInOnlyCampus)
                            return true
                        }

                        override fun onPageStarted(web: WebView, url: String?, favicon: Bitmap?) {
                            camera.cancel()
                            loaded = null
                            if (!active() || !faceNavigationAllowed(url)) {
                                web.stopLoading()
                                failure = strings.faceCheckInOpenBlocked
                            }
                        }

                        override fun doUpdateVisitedHistory(web: WebView, url: String?, isReload: Boolean) {
                            if (loaded != null && loaded != url) {
                                camera.cancel()
                                loaded = url
                                if (camera.used || !faceNavigationAllowed(url)) failure = strings.faceCheckInPageSwitched
                            }
                        }

                        override fun onPageFinished(web: WebView, url: String?) {
                            if (url == web.url && faceNavigationAllowed(url)) loaded = url
                        }

                        override fun onReceivedError(web: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) failure = strings.faceCheckInLoadFailed
                        }

                        override fun onRenderProcessGone(web: WebView, detail: RenderProcessGoneDetail): Boolean {
                            failure = strings.faceCheckInPageClosed
                            release(web)
                            return true
                        }
                    }
                    cookies = manager
                }
            },
            onRelease = ::release,
        )
    }
    if (webProgress < 100) ProgressLine(webProgress.takeIf { it > 0 }?.div(100f), Modifier.fillMaxWidth())
    RoundDialog(
        show = camera.confirming,
        title = strings.faceCheckInCameraDialogTitle,
        summary = if (mode == FaceStorage.SINGLE_ACCOUNT) strings.faceCheckInLegacyCamera(FACE_HOST)
        else strings.faceCheckInCameraDialogBody(FACE_HOST),
        onDismissRequest = camera::cancel,
    ) {
        DialogButtons(
            strings.faceCheckInAllowOnce,
            onConfirm = {
                camera.confirm {
                    if (permissionGranted()) camera.permissionResult(true)
                    else runCatching { permission.launch(Manifest.permission.CAMERA) }
                        .onFailure { camera.permissionResult(false) }
                }
            },
            cancel = common.cancel,
            onCancel = camera::cancel,
        )
    }
}
