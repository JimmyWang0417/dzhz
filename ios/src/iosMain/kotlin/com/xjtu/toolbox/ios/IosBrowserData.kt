package com.xjtu.toolbox.ios

import com.xjtu.toolbox.campus.IosBrowserCookie
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import platform.Foundation.NSBundle
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPCookie
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSThread
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.WebKit.WKHTTPCookieStore
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import kotlin.coroutines.resume

/**
 * 内置浏览器的 Cookie 与网页数据：每个账号一份，只在内存里，不落盘。
 * 同一个账号先后打开的网页共用，登过的网站不用再登。只在主线程用。
 */
internal object IosBrowserData {
    private var owner: String? = null
    private var store: WKWebsiteDataStore? = null
    private val pages = mutableListOf<IosBrowserModel>()

    fun storeFor(accountId: String): WKWebsiteDataStore {
        store?.takeIf { owner == accountId }?.let { return it }
        return WKWebsiteDataStore.nonPersistentDataStore().also {
            owner = accountId
            store = it
        }
    }

    fun opened(page: IosBrowserModel) {
        pages += page
    }

    fun closed(page: IosBrowserModel) {
        pages -= page
    }

    fun clear() {
        pages.toList().forEach { it.revoke() }
        // 还有网页握着这份存储时，光丢掉引用不够，里面的登录态要真的删掉
        store?.removeDataOfTypes(
            WKWebsiteDataStore.allWebsiteDataTypes(),
            modifiedSince = NSDate.dateWithTimeIntervalSince1970(0.0),
        ) {}
        owner = null
        store = null
        NSFileManager.defaultManager.removeItemAtPath(browserDownloadRoot(), null)
    }
}

/** 换账号、退出时清掉网页里的登录态与没存走的下载。哪个线程调都行。 */
internal fun clearIosBrowser() {
    if (NSThread.isMainThread) IosBrowserData.clear()
    else dispatch_async(dispatch_get_main_queue()) { IosBrowserData.clear() }
}

private fun browserDownloadRoot(): String = NSTemporaryDirectory().trimEnd('/') + "/browser-downloads"

/** 给一次下载单独建个目录：文件名要原样给用户看，又不能和上一次的撞上。 */
internal fun browserDownloadPath(name: String): String? {
    val directory = browserDownloadRoot() + "/" + NSUUID().UUIDString
    val made = NSFileManager.defaultManager.createDirectoryAtPath(
        directory, withIntermediateDirectories = true, attributes = null, error = null,
    )
    return if (made) "$directory/$name" else null
}

/** 装好了才返回：没装完就加载，第一个请求带不上登录态。 */
internal suspend fun WKHTTPCookieStore.install(cookies: List<IosBrowserCookie>) {
    for (item in cookies) {
        val url = NSURL.URLWithString(item.url) ?: continue
        val parsed = NSHTTPCookie.cookiesWithResponseHeaderFields(mapOf<Any?, Any?>("Set-Cookie" to item.setCookie), forURL = url)
        for (cookie in parsed.filterIsInstance<NSHTTPCookie>()) {
            // 系统偶尔不回调，别让网页一直打不开
            withTimeoutOrNull(3_000) {
                suspendCancellableCoroutine<Unit> { done -> setCookie(cookie) { if (done.isActive) done.resume(Unit) } }
            }
        }
    }
}

/** 网址里有中文、空格时旧系统会直接返回 null，补上转义再试。 */
internal fun browserUrl(raw: String): NSURL? = NSURL.URLWithString(raw) ?: NSURL.URLWithString(
    buildString {
        for (byte in raw.encodeToByteArray()) {
            val code = byte.toInt() and 0xFF
            val char = code.toChar()
            if (code in 0x21..0x7E && char !in "\"<>\\^`{|}") append(char)
            else append('%').append(code.toString(16).uppercase().padStart(2, '0'))
        }
    },
)

/**
 * 系统许不许用明文 HTTP 打开这个网站。以 Info.plist 里逐个放行的为准，不在代码里另抄一份名单。
 */
internal fun iosCleartextAllowed(host: String): Boolean {
    val security = NSBundle.mainBundle.objectForInfoDictionaryKey("NSAppTransportSecurity") as? Map<*, *>
    val domains = security?.get("NSExceptionDomains") as? Map<*, *> ?: return false
    return domains.any { (name, value) ->
        val domain = (name as? String)?.lowercase() ?: return@any false
        val rule = value as? Map<*, *> ?: return@any false
        rule.isOn("NSExceptionAllowsInsecureHTTPLoads") &&
            (host == domain || (rule.isOn("NSIncludesSubdomains") && host.endsWith(".$domain")))
    }
}

/** plist 里的布尔取出来可能是 Boolean，也可能还是 NSNumber（文字是 1）。 */
private fun Map<*, *>.isOn(key: String): Boolean = this[key]?.toString().let { it == "true" || it == "1" }
