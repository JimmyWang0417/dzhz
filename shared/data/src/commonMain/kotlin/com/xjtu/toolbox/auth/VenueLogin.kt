// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException

/** 场馆业务只从这里选择请求目标。网页登录落点不具备业务提交能力。 */
internal enum class VenueEndpoint(val path: String, val post: Boolean = false) {
    PRODUCTS("/web/product/productData.html"),
    AVAILABLE("/web/product/findOkArea.html"),
    OCCUPIED("/web/product/findLockArea.html"),
    ORDERS("/web/yyuser/searchorder.html"),
    CAPTCHA("/gen"),
    BOOK("/web/order/tobook.html", true),
    CANCEL("/web/order/delorder.html", true);

    val url = VenueBrowserLinks.BASE + path

    companion object {
        /** 只有已声明的查询能当查询发。下单和取消的结果不确定时不能再提交。 */
        fun canReplay(request: CasRequest): Boolean {
            if (request.form != null || request.json != null) return false
            val target = request.url.substringBefore('?')
            return entries.any { !it.post && it.url == target }
        }

        /** 被登录拦下后能补发的：查询，以及取消（已经取消的再取消一次，结果一样）。下单不补发。 */
        fun canReplayOnExpired(request: CasRequest): Boolean = canReplay(request) || request.url == CANCEL.url

        const val PAGE_SIZE = 8
        fun products(page: Int) = "${PRODUCTS.url}?page=$page&rows=$PAGE_SIZE&merccode=100001&remark=defaultProList"
        fun accepts(path: String, post: Boolean) = entries.any { it.path == path && it.post == post }
    }
}

/**
 * 体育场馆预订系统登录（202.117.17.144:8080）。
 *
 * 认证链路：
 * 1. org.xjtu.edu.cn 开放平台 OAuth2（appId=1659）
 * 2. → CAS → `202.117.17.144:8080/web/cas/oauth2url.html?code=…`
 * 3. 场馆站下发 SESSION cookie → 302 → `/web/index.html`
 *
 * 会话凭据：8080 端口上的 SESSION cookie。
 *
 * 早前这里走的是另一套部署（CAS client_id=1439 → 80 端口的 `/xjtu/…`，业务路径不带
 * `/web/` 前缀）。那套会话很不稳定、订单接口也取不到数据，改成本文件现在这套。
 */
class VenueLogin internal constructor(
    session: CasClient?,
    visitorId: String?,
    cachedRsaKey: String?,
    requireHttpsCredentials: Boolean,
) : XJTULogin(
    loginUrl = VENUE_OAUTH_URL,
    existingClient = session,
    visitorId = visitorId,
    cachedRsaKey = cachedRsaKey,
    requireHttpsCredentials = requireHttpsCredentials,
) {
    // 保留原有 JVM 站点传输行为，包括本地 HTTP 测试桩与旧版落地页。
    constructor(session: CasClient? = null, visitorId: String? = null, cachedRsaKey: String? = null) :
        this(session, visitorId, cachedRsaKey, requireHttpsCredentials = false)

    companion object {
        internal const val NOT_LOGGED_IN = "USERNOTLOGINYET"
        internal fun expired(path: String, body: String?) =
            path.startsWith("/web/login/") || body?.contains(NOT_LOGGED_IN) == true

        private const val TAG = "VenueLogin"

        /** 业务基址。所有接口都在 `/web/` 下。 */
        const val BASE_URL = VenueBrowserLinks.BASE

        /**
         * 支付页与业务接口使用同一部署，且要求浏览器自身的会话，
         * 不能把 App 内的 cookie 拼进 URL。
         */
        const val PAY_BASE_URL = VenueBrowserLinks.WEB

        const val VENUE_OAUTH_URL = VenueBrowserLinks.LOGIN

        /** 探活接口。返回 JSON 数组即认为会话有效。 */
        private val PROBE_URL = VenueEndpoint.products(1)
    }

    override fun postLogin(response: CasResponse) {
        Log.d(TAG, "postLogin: finalUrl=${response.casResponseUrl().toString().redactUrl()}")

        // 首页里带 userno 才算真拿到身份；只看落点 URL 不够，未登录时同样会停在站内
        var sessionValid = try {
            client.casCall(CasRequest(VenueBrowserLinks.HOME)).casUse { it.casText() }.hasUserNo()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

        if (!sessionValid) {
            Log.w(TAG, "postLogin: index 未包含有效 userno，回退探活接口")
            sessionValid = validateLogin()
        }
        if (!sessionValid) throw RuntimeException("登录失败：无法建立场馆系统会话")
    }

    private fun validateLogin(): Boolean = try {
        client.casCall(CasRequest(PROBE_URL, mapOf("Referer" to VenueBrowserLinks.HOME))).casUse { resp ->
            val body = resp.casText()
            // 未登录时这里会返回登录跳转页而非 JSON 数组
            resp.code == 200 && body.trimStart().startsWith("[") && body.trimStart() != "[]"
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }
}

/**
 * 未登录时 `/web/index.html` 也能打开，但 userno 是空的，
 * 所以要连值一起看，不能只判断字段出现过。
 */
private fun String.hasUserNo(): Boolean {
    val at = indexOf("userno")
    if (at < 0) return false
    return !substring(at, minOf(length, at + 50)).contains("value=\"\"")
}
