package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.network.SUPERAPP_UA_SUFFIX
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*

/**
 * 统一身份认证「扫码登录」——用本 App 已建立的 CAS 会话去授权电脑端登录。
 *
 * 二维码内容即 scan URL。认证打在 login.xjtu.edu.cn（校外经 WebVPN 反代，同一台 CAS）：
 *  - Cookie `TGC`：任意一次 CAS 登录后即在对应 backend 的 cookie jar 里
 *  - Header `x-id-token`：一网通办登录链解出，官方 SPA 无差别附加；真正校验的是 TGC
 *  - UA 必须以 `" SuperApp"` 结尾，否则 CAS 判「不支持当前客户端」；扫码接口不校验 TGC 绑定的 UA
 *
 * 官方 App 的时序（电脑端靠轮询感知）：
 * ```
 *   1. GET  /cas/qr/scan/{ticket}        → 电脑立刻变成「已扫描，请确认」
 *   2. GET  /cas/qr/authorize/{ticket}   → 确认页 / webflow 上下文
 *   3. POST /cas/qr/auth/{ticket}        → 点确认后电脑才真正登录
 * ```
 * 第 1 步必须在识别到码时立刻发，不能等到用户点确认——否则电脑一直停在「请扫码」。
 */
object CasQrLogin {
    private const val ORIGIN = "https://login.xjtu.edu.cn"
    private val link = Regex(
        """(?i:https://login[.]xjtu[.]edu[.]cn)(?::443)?/cas/qr/scan/([a-zA-Z0-9_~.-]{1,512})/?(?:[?][^#\s]*)?""",
    )

    private fun parseTicket(scanned: String): String? =
        link.matchEntire(scanned.trim())?.groupValues?.get(1)?.takeUnless { it == "." || it == ".." }

    fun isXjtuQrLogin(scanned: String): Boolean = parseTicket(scanned) != null

    // Only the shared workflow constructs these requests. Raw scanned URLs never reach a client.
    class Request internal constructor(val url: String, val headers: Map<String, String>, val confirm: Boolean)
    class Response(val code: Int, val body: String = "", val loginRequired: Boolean = false)
    fun interface Transport {
        suspend fun execute(request: Request): Response
    }

    sealed class Result {
        class Scanned internal constructor(private val send: suspend () -> Result) : Result() {
            private val consumed = MutableStateFlow(false)

            /** 确认按钮独占这次授权。失败时重新扫码，不能重放。 */
            suspend fun confirm(): Result {
                currentCoroutineContext().ensureActive()
                if (!consumed.compareAndSet(false, true)) return Failed("请重新扫码")
                return send()
            }
        }
        object Success : Result()
        data class Invalid(val reason: String) : Result()
        data class Expired(val detail: String) : Result()
        data class Failed(val detail: String) : Result()
    }

    suspend fun markScanned(transport: Transport, scanned: String): Result {
        val ticket = parseTicket(scanned) ?: return Result.Invalid("不是西安交大扫码登录二维码")
        val authorize = "$ORIGIN/cas/qr/authorize/$ticket?locale=zh_CN"
        val headers = mapOf(
            "User-Agent" to APP_UA + SUPERAPP_UA_SUFFIX,
            "x-requested-with" to "com.supwisdom.xjtu",
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        )
        return guarded {
            for (url in listOf("$ORIGIN/cas/qr/scan/$ticket?locale=zh", authorize)) {
                currentCoroutineContext().ensureActive()
                val response = transport.execute(Request(url, headers, false))
                failure(response)?.let { return@guarded it }
            }
            currentCoroutineContext().ensureActive()
            Result.Scanned {
                guarded {
                    val confirmHeaders = headers + mapOf(
                        "x-requested-with" to "XMLHttpRequest",
                        "Accept" to "application/json, text/javascript, */*; q=0.01",
                        "Origin" to ORIGIN,
                        "Referer" to authorize,
                    )
                    val response = transport.execute(Request("$ORIGIN/cas/qr/auth/$ticket", confirmHeaders, true))
                    currentCoroutineContext().ensureActive()
                    failure(response) ?: parseAuthResult(response)
                }
            }
        }
    }

    private suspend fun guarded(call: suspend () -> Result): Result = try {
        call()
    } catch (e: Exception) {
        Result.Failed(FriendlyError.of(e, "扫码登录"))
    }

    private fun failure(response: Response): Result? = when {
        response.code == 404 || response.code == 410 ->
            Result.Expired("二维码已失效（${response.code}），请在电脑上重新生成")
        response.loginRequired || response.code == 401 ->
            Result.Failed("统一认证登录已失效，请稍后重试")
        response.code !in 200..299 -> Result.Failed("服务器返回 ${response.code}")
        else -> null
    }

    private fun parseAuthResult(response: Response): Result {
        if (response.code != 200) return Result.Failed("服务器返回 ${response.code}")
        return try {
            val json = Json.parseToJsonElement(response.body).jsonObject
            if (json["code"]?.jsonPrimitive?.intOrNull == 0) Result.Success
            else Result.Failed(json["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "确认未成功")
        } catch (_: Exception) {
            Result.Failed("响应解析失败")
        }
    }
}
