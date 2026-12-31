// l10n-ignore-file
package com.xjtu.toolbox.coupon

import kotlinx.coroutines.withContext
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.CouponLogin
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal object CouponProtocol {
    const val BASE_URL = "https://egc.xjtu.edu.cn"
    const val RECEIVE_URL = "$BASE_URL/page/cas/receiveCas.html?version=SAFT_VERSION"
    const val TOKEN_URL = "$BASE_URL/sso/login"
    const val LIST_URL = "$BASE_URL/app/voucher/query.page.list"
    const val DETAIL_URL = "$BASE_URL/app/voucher/query.details"
    const val ACTIVATE_URL = "$BASE_URL/app/voucher/activate"

    fun tokenUrl(code: String, userType: String, employeeNo: String) =
        "$TOKEN_URL?code=${encodeUrlComponent(code)}" +
            "&userType=${encodeUrlComponent(userType)}&employeeNo=${encodeUrlComponent(employeeNo)}"

    val headers = mapOf(
        "Accept" to "application/json, text/javascript, */*; q=0.01",
        "Content-Type" to "application/json;charset=UTF-8",
        "Origin" to BASE_URL,
        "Referer" to RECEIVE_URL,
        "X-Requested-With" to "XMLHttpRequest",
    )

    fun isActivationAuthFailure(text: String): Boolean {
        if (isLoginHtml(text) || CouponLogin.isAuthFailureBody(text)) return true
        val body = runCatching { text.safeParseJsonObject() }.getOrNull() ?: return false
        val code = body.safeGet("code")?.safeString()?.toIntOrNull() ?: return false
        return code != 200 && isAuthFailure(code, body.safeGet("msg").safeString())
    }

    fun isLoginHtml(text: String): Boolean = text.contains("<html", ignoreCase = true)

    fun isAuthFailure(code: Int, message: String): Boolean =
        code == 401 || code == 403 || message.contains("令牌")
}

/** 加餐券。[canActivate] 为假时只查不激活，后台取数用。 */
class CouponApi(
    private val site: SiteChannel,
    override val canActivate: Boolean = true,
) : CouponSource {

    override suspend fun queryCoupons(filter: CouponFilter, page: Int, pageSize: Int): CouponPage {
        val body = """
            {
              "pageNum": $page,
              "pageSize": $pageSize,
              "obj": {
                "typeId": 4,
                "status": "${filter.status}",
                "count": "${filter.count}",
                "expired": "${filter.expired}"
              },
              "json": true
            }
        """.trimIndent()
        return withContext(Dispatchers.IO) { CouponJsonParser.parsePage(parse(send(request(CouponProtocol.LIST_URL, body)))) }
    }

    override suspend fun getCouponDetail(showCardId: String): CouponDetail =
        withContext(Dispatchers.IO) {
            CouponJsonParser.parseDetail(parse(send(cardRequest(CouponProtocol.DETAIL_URL, showCardId))), showCardId)
        }

    override suspend fun activateCoupon(showCardId: String) {
        require(showCardId.isNotBlank())
        check(canActivate) { "当前仅可查询加餐券" }
        parse(send(cardRequest(CouponProtocol.ACTIVATE_URL, showCardId), SiteCall.SUBMIT))
    }

    override suspend fun loadImage(url: String): ByteArray? = if (url.isBlank()) null else site.image(url)

    private suspend fun send(request: CasRequest, call: SiteCall = SiteCall.READ): String = try {
        val reply = site.send(request, call)
        // 激活只发一次。登录页可能是 200，要在这里认出来，不能当成激活成功
        if (call == SiteCall.SUBMIT && reply.isSuccessful && CouponProtocol.isActivationAuthFailure(reply.text)) {
            throw AuthExpiredException("加餐券")
        }
        if (!reply.isSuccessful) error("加餐券接口请求失败: HTTP ${reply.code}")
        reply.text
    } catch (_: AccountSwitchedException) {
        throw CancellationException("加餐券账号已失效")
    }

    private fun cardRequest(url: String, showCardId: String) = request(url, buildJsonObject {
        put("cardId", showCardId)
        put("json", true)
    }.toString())

    private fun request(url: String, body: String) =
        CasRequest(url, CouponProtocol.headers, json = body)

    private fun parse(text: String): JsonObject {
        if (text.isBlank()) error("服务器返回空数据")
        if (CouponProtocol.isLoginHtml(text)) throw AuthExpiredException("加餐券")
        val root = try {
            text.safeParseJsonObject()
        } catch (_: Exception) {
            error("加餐券返回了异常数据，请稍后重试")
        }
        val code = root.safeGet("code")?.safeString()?.toIntOrNull()
        if (code != null && code != 200) {
            val message = root.safeGet("msg").safeString("加餐券接口返回错误: $code")
            if (CouponProtocol.isAuthFailure(code, message)) throw AuthExpiredException("加餐券")
            error(message)
        }
        return root
    }
}
