package com.xjtu.toolbox.ios

import com.xjtu.toolbox.browser.BrowserDownload
import com.xjtu.toolbox.browser.browserDownload
import com.xjtu.toolbox.browser.browserDownloadFileName
import com.xjtu.toolbox.browser.browserDownloadResult
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import kotlinx.cinterop.ObjCSignatureOverride
import platform.Foundation.NSData
import platform.Foundation.NSError
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLResponse
import platform.WebKit.WKDownload
import platform.WebKit.WKDownloadDelegateProtocol
import platform.WebKit.WKFrameInfo
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationResponse
import platform.WebKit.WKNavigationResponsePolicy
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWindowFeatures
import platform.darwin.NSObject
import com.xjtu.toolbox.ios.l10n.IosStrings

// WebKit 对这些 delegate 都是弱引用，由 IosBrowserModel 留着。

/** 证书与 HTTP 认证的回调故意不实现：证书有问题就让系统照默认拒绝。 */
internal class IosBrowserNavigation(private val page: IosBrowserModel) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) = decisionHandler(page.decide(decidePolicyForNavigationAction))

    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationResponse: WKNavigationResponse,
        decisionHandler: (WKNavigationResponsePolicy) -> Unit,
    ) {
        val response = decidePolicyForNavigationResponse.response
        val attachment = (response as? NSHTTPURLResponse)?.valueForHTTPHeaderField("Content-Disposition")
            ?.trimStart()?.startsWith("attachment", ignoreCase = true) == true
        if (page.faceCheckIn && (attachment || !decidePolicyForNavigationResponse.canShowMIMEType ||
                !faceNavigationAllowed(response.URL?.absoluteString))) {
            if (decidePolicyForNavigationResponse.forMainFrame) page.faceResponseBlocked()
            decisionHandler(WKNavigationResponsePolicy.WKNavigationResponsePolicyCancel)
            return
        }
        decisionHandler(
            if (attachment || !decidePolicyForNavigationResponse.canShowMIMEType) {
                WKNavigationResponsePolicy.WKNavigationResponsePolicyDownload
            } else {
                WKNavigationResponsePolicy.WKNavigationResponsePolicyAllow
            },
        )
    }

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) = page.started()

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didCommitNavigation: WKNavigation?) = page.committed()

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) = page.finished()

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailProvisionalNavigation: WKNavigation?, withError: NSError) =
        page.failed(withError)

    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, didFailNavigation: WKNavigation?, withError: NSError) =
        page.failed(withError)

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) = page.crashed()

    override fun webView(webView: WKWebView, navigationAction: WKNavigationAction, didBecomeDownload: WKDownload) {
        page.downloads.adopt(didBecomeDownload)
    }

    override fun webView(webView: WKWebView, navigationResponse: WKNavigationResponse, didBecomeDownload: WKDownload) {
        page.downloads.adopt(didBecomeDownload)
    }
}

internal class IosBrowserPanels(private val page: IosBrowserModel) : NSObject(), WKUIDelegateProtocol {
    // 系统负责弹出相机授权。考勤只允许本科生页面自己的主框架请求视频。
    override fun webView(
        webView: WKWebView,
        requestMediaCapturePermissionForOrigin: platform.WebKit.WKSecurityOrigin,
        initiatedByFrame: WKFrameInfo,
        type: platform.WebKit.WKMediaCaptureType,
        decisionHandler: (platform.WebKit.WKPermissionDecision) -> Unit,
    ) {
        val origin = requestMediaCapturePermissionForOrigin
        val allowed = !page.faceCheckIn || (
            page.canRequestFaceCamera() && webView === page.webView && initiatedByFrame.mainFrame &&
                type == platform.WebKit.WKMediaCaptureType.WKMediaCaptureTypeCamera &&
                origin.protocol == "https" && origin.host == "bk-kq.xjtu.edu.cn" && (origin.port == 0L || origin.port == 443L)
            )
        if (page.faceCheckIn && allowed) page.markFaceCameraRequest()
        decisionHandler(
            if (allowed) platform.WebKit.WKPermissionDecision.WKPermissionDecisionPrompt
            else platform.WebKit.WKPermissionDecision.WKPermissionDecisionDeny,
        )
    }

    /** 要开新窗口的一律在本页打开，返回 null 就是不建新窗口。 */
    override fun webView(
        webView: WKWebView,
        createWebViewWithConfiguration: WKWebViewConfiguration,
        forNavigationAction: WKNavigationAction,
        windowFeatures: WKWindowFeatures,
    ): WKWebView? {
        page.openHere(forNavigationAction.request)
        return null
    }

    override fun webViewDidClose(webView: WKWebView) = page.onClose()

    override fun webView(
        webView: WKWebView,
        runJavaScriptAlertPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: () -> Unit,
    ) = page.dialogs.show(
        title = initiatedByFrame.site(),
        message = runJavaScriptAlertPanelWithMessage,
        choices = listOf(IosWebChoice(IosStrings.current.commonConfirm) { completionHandler() }),
        dismissed = completionHandler,
    )

    override fun webView(
        webView: WKWebView,
        runJavaScriptConfirmPanelWithMessage: String,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (Boolean) -> Unit,
    ) = page.dialogs.show(
        title = initiatedByFrame.site(),
        message = runJavaScriptConfirmPanelWithMessage,
        choices = listOf(
            IosWebChoice(IosStrings.current.commonCancel, cancel = true) { completionHandler(false) },
            IosWebChoice(IosStrings.current.commonConfirm) { completionHandler(true) },
        ),
        dismissed = { completionHandler(false) },
    )

    override fun webView(
        webView: WKWebView,
        runJavaScriptTextInputPanelWithPrompt: String,
        defaultText: String?,
        initiatedByFrame: WKFrameInfo,
        completionHandler: (String?) -> Unit,
    ) = page.dialogs.show(
        title = initiatedByFrame.site(),
        message = runJavaScriptTextInputPanelWithPrompt,
        choices = listOf(
            IosWebChoice(IosStrings.current.commonCancel, cancel = true) { completionHandler(null) },
            IosWebChoice(IosStrings.current.commonConfirm) { text -> completionHandler(text.orEmpty()) },
        ),
        input = defaultText.orEmpty(),
        dismissed = { completionHandler(null) },
    )

    /** 弹窗标题写明是哪个网站弹的，网页不能冒充 App 说话。 */
    private fun WKFrameInfo.site(): String? = browserHost(request.URL?.absoluteString.orEmpty()).ifEmpty { null }
}

/** 网页脚本调 `history.back()` 时走这里，只认主框架。 */
internal class IosBrowserBackHandler(private val page: IosBrowserModel) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) {
        if (!didReceiveScriptMessage.frameInfo.mainFrame) return
        val steps = (didReceiveScriptMessage.body as? String)?.toIntOrNull() ?: return
        if (!page.back(steps.coerceIn(1, 50))) page.onClose()
    }
}

/**
 * 网页里点开的下载：先存到临时目录，下完弹系统分享面板，「存储到文件」在里面。
 * 请求由网页自己的会话发，登录态不经过 App。
 */
internal class IosBrowserDownloads(private val page: IosBrowserModel) : NSObject(), WKDownloadDelegateProtocol {
    private val running = mutableMapOf<WKDownload, String?>()

    fun adopt(download: WKDownload) {
        running[download] = null
        download.delegate = this
        page.downloadStarted()
    }

    override fun download(
        download: WKDownload,
        decideDestinationUsingResponse: NSURLResponse,
        suggestedFilename: String,
        completionHandler: (NSURL?) -> Unit,
    ) {
        val url = decideDestinationUsingResponse.URL?.absoluteString.orEmpty()
        val header = (decideDestinationUsingResponse as? NSHTTPURLResponse)?.valueForHTTPHeaderField("Content-Disposition")
        val name = browserDownloadFileName(header, url, suggestedFilename, decideDestinationUsingResponse.MIMEType)
        val path = browserDownloadPath(name)
        if (path == null) {
            // 传 null 是取消，后面不一定再回调失败
            running.remove(download)
            completionHandler(null)
            showFailure(browserDownloadResult(null))
            page.downloadEnded(null)
            return
        }
        running[download] = path
        val plan = browserDownload(url, controlled = false, suggestedName = name)
        if (plan is BrowserDownload.Http) showBriefMessage(plan.startMessage)
        completionHandler(NSURL.fileURLWithPath(path))
    }

    override fun downloadDidFinish(download: WKDownload) {
        val path = running.remove(download) ?: return
        page.downloadEnded(path)
    }

    override fun download(download: WKDownload, didFailWithError: NSError, resumeData: NSData?) {
        if (download !in running) return
        running.remove(download)
        showFailure(browserDownloadResult(null))
        page.downloadEnded(null)
    }

    /** 离开网页时没下完的一律停掉。 */
    fun cancelAll() {
        val left = running.keys.toList()
        running.clear()
        for (download in left) {
            download.delegate = null
            download.cancel(null)
        }
    }
}
