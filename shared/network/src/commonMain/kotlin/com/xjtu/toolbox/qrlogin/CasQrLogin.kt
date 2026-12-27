package com.xjtu.toolbox.qrlogin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.network.APP_UA
import com.xjtu.toolbox.network.SUPERAPP_UA_SUFFIX
import kotlinx.coroutines.CancellationException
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
    const val ORIGIN = "https://login.xjtu.edu.cn"
    private const val BASE = "$ORIGIN/cas/qr"
    private const val USER_AGENT = APP_UA + SUPERAPP_UA_SUFFIX
    private const val SCAN_CLIENT = "com.supwisdom.xjtu"
    private const val CONFIRM_CLIENT = "XMLHttpRequest"

    private const val CLIENT_HEADER = "x-requested-with"
    private const val AGENT_HEADER = "User-Agent"

    fun isClientHeader(name: String, value: String) =
        name.equals(AGENT_HEADER, true) && value == USER_AGENT ||
            name.equals(CLIENT_HEADER, true) && (value == SCAN_CLIENT || value == CONFIRM_CLIENT)

    private fun scanUrl(ticket: String) = "$BASE/scan/$ticket?locale=zh"
    private fun authorizeUrl(ticket: String) = "$BASE/authorize/$ticket?locale=zh_CN"
    private fun confirmUrl(ticket: String) = "$BASE/auth/$ticket"

    /** 是不是这里生成的请求地址（连 locale 一起比）。只有确认那一步是 POST。 */
    fun acceptsRequest(url: String, post: Boolean): Boolean {
        if (!url.startsWith("$BASE/")) return false
        val ticket = url.substringBefore('?').substringAfterLast('/')
        if (parseTicket(scanUrl(ticket)) != ticket) return false
        return url == confirmUrl(ticket) || !post && (url == scanUrl(ticket) || url == authorizeUrl(ticket))
    }

    private val link = Regex("""(?i:https?://login[.]xjtu[.]edu[.]cn)(?::\d+)?/([^?#\s\\]*)(?:[?#]\S*)?""")
    private val ticketShape = Regex("""[a-zA-Z0-9_~.!$&'()*+,;=:@%-]{1,1024}""")

    /** 认统一认证的域名和路径里的 `qr`，码取 `scan` 后面那段，没有 `scan` 就取最后一段；其余怎么拼由学校定。 */
    private fun parseTicket(scanned: String): String? {
        val path = link.matchEntire(scanned.trim())?.groupValues?.get(1)?.split('/')?.filter { it.isNotEmpty() } ?: return null
        if ("qr" !in path) return null
        val scan = path.indexOf("scan")
        val ticket = (if (scan >= 0) path.getOrNull(scan + 1) else path.last()) ?: return null
        return ticket.takeIf { ticketShape.matches(it) && it !in setOf(".", "..", "qr", "scan", "authorize", "auth") }
    }

    fun isXjtuQrLogin(scanned: String): Boolean = parseTicket(scanned) != null

    // 请求只在这里拼，扫到的原始地址不会交给客户端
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
                if (!consumed.compareAndSet(false, true)) return Failed(NetworkStrings.current.qrLoginRescan)
                return send()
            }
        }
        object Success : Result()
        data class Invalid(val reason: String) : Result()
        data class Expired(val detail: String) : Result()
        data class Failed(val detail: String) : Result()
    }

    suspend fun markScanned(transport: Transport, scanned: String): Result {
        val ticket = parseTicket(scanned) ?: return Result.Invalid(NetworkStrings.current.qrLoginInvalidCode)
        val authorize = authorizeUrl(ticket)
        val headers = mapOf(
            AGENT_HEADER to USER_AGENT,
            CLIENT_HEADER to SCAN_CLIENT,
            "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        )
        return guarded {
            currentCoroutineContext().ensureActive()
            val scan = transport.execute(Request(scanUrl(ticket), headers, false))
            // 码失效、登录失效才拦；其他状态码不耽误去确认，真有问题确认时会报
            if (scan.code in REFUSED || scan.loginRequired) return@guarded checkNotNull(failure(scan))
            // 这一步只是照官方 App 走一遍确认页，结果不影响第 3 步：不成也继续，真有问题确认时会报
            currentCoroutineContext().ensureActive()
            transport.execute(Request(authorize, headers, false))
            currentCoroutineContext().ensureActive()
            Result.Scanned {
                guarded {
                    val confirmHeaders = headers + mapOf(
                        CLIENT_HEADER to CONFIRM_CLIENT,
                        "Accept" to "application/json, text/javascript, */*; q=0.01",
                        "Origin" to ORIGIN,
                        "Referer" to authorize,
                    )
                    val response = transport.execute(Request(confirmUrl(ticket), confirmHeaders, true))
                    currentCoroutineContext().ensureActive()
                    failure(response) ?: parseAuthResult(response)
                }
            }
        }
    }

    private suspend fun guarded(call: suspend () -> Result): Result = try {
        call()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.Failed(FriendlyError.of(e, NetworkStrings.current.qrLoginAction))
    }

    private val REFUSED = setOf(401, 404, 410)

    private fun failure(response: Response): Result? = when {
        response.code == 404 || response.code == 410 ->
            Result.Expired(NetworkStrings.current.qrLoginExpired(response.code))
        response.loginRequired || response.code == 401 ->
            Result.Failed(NetworkStrings.current.qrLoginCasExpired)
        response.code !in 200..299 -> Result.Failed(NetworkStrings.current.qrLoginServerStatus(response.code))
        else -> null
    }

    private fun parseAuthResult(response: Response): Result {
        if (response.code != 200) return Result.Failed(NetworkStrings.current.qrLoginServerStatus(response.code))
        return try {
            val json = Json.parseToJsonElement(response.body).jsonObject
            if (json["code"]?.jsonPrimitive?.intOrNull == 0) Result.Success
            else Result.Failed(json["message"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: NetworkStrings.current.qrLoginConfirmFailed)
        } catch (_: Exception) {
            Result.Failed(NetworkStrings.current.qrLoginParseFailed)
        }
    }
}
