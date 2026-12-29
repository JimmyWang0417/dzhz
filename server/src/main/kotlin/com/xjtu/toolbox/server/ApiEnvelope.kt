package com.xjtu.toolbox.server

import com.xjtu.toolbox.server.l10n.ServerStrings
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** `/api/…` 的信封（`docs/api-contract.md`「通用形状」）：`{ code, data, message }`。 */
@Serializable
data class ApiEnvelope<T>(
    val code: Int,
    val data: T? = null,
    val message: String? = null,
) {
    companion object {
        /** `code == 0`：成功。 */
        const val CODE_OK = 0

        fun <T> ok(data: T? = null): ApiEnvelope<T> = ApiEnvelope(CODE_OK, data)
    }
}

/** `/api/…` 的失败码与本端写死的中文短句。 */
object ApiErrors {

    /** 无令牌 / 令牌不对。消息要说清「怎么办」，不能只说「Unauthorized」。 */
    const val UNAUTHORIZED = 401
    val UNAUTHORIZED_MESSAGE: String get() = ServerStrings.current.apiUnauthorized

    /** 端点不存在。 */
    const val NOT_FOUND = 404
    val NOT_FOUND_MESSAGE: String get() = ServerStrings.current.apiNotFound

    /** 请求体不是这个端点要的形状（少了字段 / 不是 JSON）。 */
    const val BAD_REQUEST = 400

    /** 登录没有成功，且用户得改点什么（凭据不对 / 短信二验被取消或被拒）—— 再来一次同样的请求也不会变。 */
    const val LOGIN_FAILED = 401

    /** 登录/取数中途是上游或网络的故障（非「用户输入错」那一类）：同样的请求稍后重试可能就成功。 */
    const val UPSTREAM_FAILED = 502

    /** 另一次登录（含挂起的短信二验）还没跑完。 */
    const val LOGIN_BUSY = 409
    val LOGIN_BUSY_MESSAGE: String get() = ServerStrings.current.apiLoginBusy

    /** 上游明确说这次写动作不成（座位已被他人预约 / 已有别的预约 / 不在开放时间 / 当前预约上没有这个操作）。 */
    const val ACTION_REJECTED = 409

    /**
     * 写账号要求在 HTTPS 下。
     *
     * 与 [BAD_REQUEST] 分开单列：客户端靠这个码决定「把启用 HTTPS 的指引摆到用户面前」，
     * 而 400 只意味着「这次请求本身写错了」。
     */
    const val HTTPS_REQUIRED = 403

    /** 密码类写端点在明文 HTTP 上的拒绝文案：要说清怎么开 HTTPS / 怎么弄一张自签证书。 */
    val HTTPS_REQUIRED_MESSAGE: String get() = ServerStrings.current.apiHttpsRequired

    val LOGIN_BODY_MESSAGE: String get() = ServerStrings.current.apiLoginBody

    val MFA_BODY_MESSAGE: String get() = ServerStrings.current.apiMfaBody

    fun unauthorized(): ApiEnvelope<Unit> = ApiEnvelope(UNAUTHORIZED, message = UNAUTHORIZED_MESSAGE)

    fun notFound(): ApiEnvelope<Unit> = ApiEnvelope(NOT_FOUND, message = NOT_FOUND_MESSAGE)

    fun httpsRequired(): ApiEnvelope<Unit> = ApiEnvelope(HTTPS_REQUIRED, message = HTTPS_REQUIRED_MESSAGE)

    fun badRequest(message: String): ApiEnvelope<Unit> = ApiEnvelope(BAD_REQUEST, message = message)

    /** [message] 是 `:shared:model` 的 `FriendlyError` 给的中文短句（保证不含学号/姓名）。 */
    fun loginFailed(message: String, retryable: Boolean): ApiEnvelope<Unit> =
        ApiEnvelope(if (retryable) UPSTREAM_FAILED else LOGIN_FAILED, message = message)

    fun loginBusy(): ApiEnvelope<Unit> = ApiEnvelope(LOGIN_BUSY, message = LOGIN_BUSY_MESSAGE)
}

/** 出网用的 JSON：与 `:shared:model` 的 [AppJson] 同一份配置，只多开一个 `explicitNulls`。 */
internal val ApiJson: Json = Json(AppJson) { explicitNulls = true }
