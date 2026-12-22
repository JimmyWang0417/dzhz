package com.xjtu.toolbox.coupon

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

/** The original coupon protocol. Each host supplies its authenticated transport. */
internal class CouponApiCore(
    private val read: suspend (CasRequest) -> String,
    private val write: (suspend (CasRequest) -> String)? = null,
    private val image: suspend (String) -> ByteArray? = { null },
) : CouponSource {
    override val canActivate: Boolean get() = write != null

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
        return CouponJsonParser.parsePage(parse(read(request(CouponProtocol.LIST_URL, body))))
    }

    override suspend fun getCouponDetail(showCardId: String): CouponDetail =
        CouponJsonParser.parseDetail(parse(read(cardRequest(CouponProtocol.DETAIL_URL, showCardId))), showCardId)

    override suspend fun activateCoupon(showCardId: String) {
        require(showCardId.isNotBlank())
        val send = checkNotNull(write) { "当前仅可查询加餐券" }
        parse(send(cardRequest(CouponProtocol.ACTIVATE_URL, showCardId)))
    }

    override suspend fun loadImage(url: String): ByteArray? = if (url.isBlank()) null else image(url)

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
