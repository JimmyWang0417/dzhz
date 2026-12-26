package com.xjtu.toolbox.core.net

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin
import platform.Foundation.NSURLRequestReloadIgnoringLocalCacheData

/**
 * iOS 用 Darwin 引擎（NSURLSession）。其余超时 / 重试由 [createToolboxClient] 之上的各调用方自己配，与其它端一致。
 *
 * 系统自带的 Cookie、缓存、凭据三处都是全 App 共用一份：不关的话换了账号还会带着上一个人的，
 * 学校的页面也会被缓存下来。Cookie 由各会话自己管。
 */
actual fun toolboxEngine(): HttpClientEngine = Darwin.create {
    configureSession {
        setHTTPCookieStorage(null)
        setHTTPShouldSetCookies(false)
        setURLCredentialStorage(null)
        setURLCache(null)
        setRequestCachePolicy(NSURLRequestReloadIgnoringLocalCacheData)
    }
}
