// l10n-ignore-file
package com.xjtu.toolbox.attendance

import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.obj
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException

private const val TAG = "AttendanceLogin"

/**
 * 考勤（kq.xjtu.edu.cn/sa）登录。
 *
 * 入口走 CAS，回调带 `loginRequestId` + `ticket`，再 POST `/sa/auth/cas/exchange`
 * 换成业务令牌。换票请求必须带 `Content-Type: application/json`，缺了服务端回 code 500。
 *
 * 校外走网关靠的是传进来的 client 上的 WebVPN 改写拦截器，这里只拼原始域名。
 */
class AttendanceLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
    /**
     * 已知的账号类型（本科/研究生）时，直接去对应业务站（bk-kq / yjs-kq）的 CAS
     * 入口登录，跳过"先登门户、门户答复 systemSelectionRequired、再选子系统重登
     * 一遍"这三次往返。实际打的是哪个 host 由 postLogin 从请求链反查（[initialHost]），
     * 猜错身份时退回门户。
     */
    knownAccountType: XJTULogin.AccountType? = null,
) : XJTULogin(entryUrlFor(knownAccountType), session, visitorId, cachedRsaKey) {

    var authToken: String? = null
        private set

    /**
     * 这个账号实际所在的考勤站点根地址。
     *
     * 考勤现在是**三个域名**：`kq.xjtu.edu.cn` 是门户，本科业务在 `bk-kq.xjtu.edu.cn`，
     * 研究生业务在 `yjs-kq.xjtu.edu.cn`。门户自己不签业务令牌，它的交换接口回的是
     * `systemSelectionRequired: true`，要再去对应业务站各走一遍 CAS（见 [selectBusinessSystem]）。
     *
     * 路径前缀三边一致（都是 `/sa`），变的只是主机，所以只认落地页的 host。
     */
    var resolvedBaseUrl: String? = null
        private set

    /** 交换与探活都要打到 [resolvedBaseUrl]；还没解析出来时退回默认。 */
    private val baseUrl: String get() = resolvedBaseUrl ?: BASE_URL

    override fun postLogin(response: CasResponse) {
        // 这一轮到底打的是直连业务站还是门户，从 response 的原始请求链反查
        val intendedHost = initialHost(response)
        val wasDirect = intendedHost != null && !intendedHost.equals(HOST, ignoreCase = true)
        try {
            if (consumeLanding(response.casUrl, lastResponseBody, intendedHost = intendedHost)) return
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!wasDirect) throw e
            // 直连猜错了账号类型（比如本科账号被当成研究生去敲 yjs-kq）最常见的表现
            // 就是交换直接报错——门户会自己认出真实身份，退回去让它选。
            Log.w(TAG, "直连 $intendedHost 没成，退回门户：${e.message}")
            fallbackToPortal()
            return
        }
        if (wasDirect) {
            // 落地了但没给票据：同样退回门户，让它自己判断该进哪个子系统。
            fallbackToPortal()
            return
        }
        // 门户流程：重来一次只为了「这一轮压根没拿到票」的情况。
        // 拿到票但交换失败时 consumeLanding 会直接抛，不会走到这里——
        // 那种情况下再跑一遍会带着已经被消费掉的 ticket，
        // 换回一句「CAS登录浏览器绑定无效或已失效」，把真正的失败原因盖掉。
        fallbackToPortal()
    }

    private fun fallbackToPortal() {
        client.casCall(CasRequest(LOGIN_URL)).casUse { retry ->
            val body = retry.casText()
            if (!consumeLanding(retry.casUrl, body)) {
                throw RuntimeException("考勤系统登录没有完成，请稍后重试")
            }
        }
    }

    /**
     * 找回这一轮 CAS 是替哪个考勤站走的，用来判断走的是直连业务站还是门户，
     * 不依赖任何子类属性。
     *
     * 不能只看链条起点：账号密码登录时传进来的是 POST `login.xjtu.edu.cn/cas/login`
     * 的响应，起点是 CAS 自己。所以沿重定向链 把每一跳的地址和它的
     * `service` 参数都看一遍（WebVPN 网关地址先还原），认出已知考勤域名才算数；
     * 一个都认不出（比如回调落在内网 IP）返回 null，按门户流程处理。
     */
    private fun initialHost(response: CasResponse): String? {
        val known = listOf(UNDERGRAD_HOST, GRADUATE_HOST, HOST)
        fun kqHostOf(raw: String?): String? {
            val url = raw?.let(::casUrlOrNull) ?: return null
            val plain = casPlainUrl(url)
            plain.host.lowercase().takeIf { it in known }?.let { return it }
            return plain.casParameter("service")?.let { kqHostOf(it) }
        }
        return response.casRoute().firstNotNullOfOrNull { kqHostOf(it.toString()) }
    }

    /**
     * @param intendedHost 已知这一轮 CAS 就是打给这个业务站时传入（[loginAt] 直连、
     * 或 [postLogin] 判断出这轮是直连业务站），[rememberBase]/[normalizeRedirect]
     * 就不用再去猜落地页的 host——落地页有时会变成内网 IP（202.117.22.36），猜的话
     * 只会猜回门户，而门户不签业务令牌，交换必然失败。
     */
    private fun consumeLanding(url: CasUrl, body: String, hops: Int = 0, intendedHost: String? = null): Boolean {
        if (hops > 2) return false
        val normalized = normalizeRedirect(url, intendedHost)
        val loginRequestId = normalized.casParameter("loginRequestId")?.trim()
        val ticket = normalized.casParameter("ticket")?.trim()
        rememberBase(normalized, intendedHost)
        if (!loginRequestId.isNullOrBlank() && !ticket.isNullOrBlank()) {
            applyExchange(loginRequestId, ticket, hops)
            return !authToken.isNullOrBlank()
        }
        extractToken(body)?.let {
            authToken = it
            return true
        }
        return false
    }

    /**
     * 记下落地页所在的考勤站。
     *
     * [intendedHost] 已知时直接采信、不看落地页——这是"力"而非"猜"，专治落地页
     * 变成内网 IP、看不出 host 的情况。没有 [intendedHost] 时才退回旧逻辑：只认
     * `*.xjtu.edu.cn` 下带 `kq` 的主机，落地页可能是 CAS 自己的域名或别的中转，
     * 照单全收会把令牌打到不相干的地方去。
     */
    private fun rememberBase(url: CasUrl, intendedHost: String? = null) {
        if (!intendedHost.isNullOrBlank()) {
            resolvedBaseUrl = "https://$intendedHost$ROOT"
            return
        }
        // WebVPN 模式下落地页的 host 是网关，真实域名藏在路径里，先还原再判。
        // 不还原的话这里认不出 kq，基址会停在默认值，业务请求又打回直连。
        val plain = casPlainUrl(url)
        val host = plain.host.lowercase()
        if (host in setOf(HOST, UNDERGRAD_HOST, GRADUATE_HOST)) {
            resolvedBaseUrl = "https://$host$ROOT"
        }
    }

    private fun applyExchange(loginRequestId: String, ticket: String, hops: Int) {
        val data = exchange(loginRequestId, ticket)
        val token = data.get("tokenValue")?.takeIf { !it.isNull }?.stringValue?.trim().orEmpty()
        if (token.isNotEmpty()) {
            authToken = token
            return
        }
        // 门户不签业务令牌，只告诉你「还得选一个系统」。以前这里当成失败直接抛
        // 「交换登录票据未返回业务令牌」，表现就是考勤怎么都打不开。
        if (data.get("systemSelectionRequired")?.takeIf { !it.isNull }?.booleanValue == true) {
            selectBusinessSystem(data, hops)
            return
        }
        val handoff = data.get("handoffPath")?.takeIf { !it.isNull }?.stringValue?.trim().orEmpty()
        if (!isSafeHandoffPath(handoff)) {
            val msg = data.get("message")?.takeIf { !it.isNull }?.stringValue
            throw RuntimeException("考勤系统登录失败：${msg ?: "交换登录票据未返回业务令牌"}")
        }
        followHandoff(handoff).casUse { resp ->
            val body = resp.casText()
            if (!consumeLanding(resp.casUrl, body, hops + 1)) {
                throw RuntimeException("考勤系统研究生交接后仍未取得业务令牌")
            }
        }
    }

    /**
     * 门户要求选系统时，替用户选掉。
     *
     * 门户 `/auth/portal/context` 会把本科、研究生两块的可用性都列出来，形如
     * `{"undergraduate":{"scope":"BK","available":true,...},"graduate":{"scope":"YJS",
     * "available":false,"status":"NOT_LAUNCHED","message":"研究生考勤系统暂未上线"}}`。
     * 取第一个 available 的，再去它自己的域名重走一遍 CAS——业务令牌只有业务站会签。
     *
     * scope 到域名的映射是部署常量，门户前端也是写死的，不从接口返回值里推。
     */
    private fun selectBusinessSystem(exchangeData: JsonObject, hops: Int) {
        val target = loginTargetOf(exchangeData)
        val context = portalContext()
        val choices = listOf("undergraduate" to UNDERGRAD_HOST, "graduate" to GRADUATE_HOST)
        val unavailable = mutableListOf<String>()
        for ((key, host) in choices) {
            val node = context.obj(key) ?: continue
            if (node.get("available")?.takeIf { !it.isNull }?.booleanValue != true) {
                node.get("message")?.takeIf { !it.isNull }?.stringValue?.trim()
                    ?.ifBlank { null }?.let { unavailable += it }
                continue
            }
            if (loginAt(host, target, hops)) return
        }
        // 一个都进不去：门户自己给的说明比我们编的准（「暂未上线」「没有您的用户信息」）。
        throw RuntimeException(
            unavailable.distinct().joinToString("；").ifBlank {
                "考勤系统没有可进入的子系统，请在网页端确认账号是否已开通。"
            }
        )
    }

    /** 门户在四个业务入口中择一跳转，仅学生账号有研究生交接逻辑。 */
    internal enum class Terminal(val target: String) {
        STUDENT_PC("student-pc"), STUDENT_H5("student-h5"), TEACHER_PC("teacher-pc"), TEACHER_H5("teacher-h5");

        val loginPath = "$LOGIN_PREFIX$target"
        val landingPath = "/$target"
        fun entry(host: String) = "https://$host$loginPath"
    }

    private fun loginTargetOf(data: JsonObject): Terminal {
        val terminal = data.get("terminal")?.takeIf { !it.isNull }?.stringValue?.trim()
        val channel = data.get("entryChannel")?.takeIf { !it.isNull }?.stringValue?.trim()
        return terminalFor(terminal, channel)
    }

    private fun portalContext(): JsonObject {
        client.casCall(CasRequest("$baseUrl$CONTEXT", headers)).casUse { resp ->
            val body = resp.casText()
            if (resp.code !in 200..299) throw RuntimeException("考勤门户读取失败 (HTTP ${resp.code})")
            val json = body.safeParseJsonObject()
            if (json.get("code")?.takeIf { !it.isNull }?.intValue != 0) {
                val msg = json.get("message")?.takeIf { !it.isNull }?.stringValue
                throw RuntimeException("考勤门户读取失败：${msg ?: "响应异常"}")
            }
            return json.obj("data")
                ?: throw RuntimeException("考勤门户响应缺少 data")
        }
    }

    /**
     * 去某个业务站重走一遍 CAS 并消费落地页。拿到令牌返回 true。
     *
     * 交换必须打到 `host` 本身，不能指望从落地页猜——落地页偶尔会是内网 IP
     * （202.117.22.36），猜的话会退回门户，门户不签业务令牌，交换必然失败。
     * 显式把 `host` 当 intendedHost 传下去，强制 base/exchange 落在这里。
     */
    private fun loginAt(host: String, target: Terminal, hops: Int): Boolean {
        val entry = target.entry(host)
        val pair = casAuthenticate(entry) ?: return false
        val landed = casUrlOrNull(pair.second) ?: return false
        return try {
            consumeLanding(landed, pair.first, hops + 1, intendedHost = host)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 某一侧没开通会在这里抛（104 之类），不该连累还没试的另一侧。
            Log.w(TAG, "进 $host 失败：${e.message}")
            false
        }
    }

    private fun exchange(loginRequestId: String, ticket: String): JsonObject {
        client.casSingleHop(exchangeRequest(baseUrl, loginRequestId, ticket)).casUse { resp ->
            val body = resp.casText()
            if (resp.code !in 200..299) throw RuntimeException("考勤系统登录交换失败 (HTTP ${resp.code})")
            val json = body.safeParseJsonObject()
            val code = json.get("code")?.takeIf { !it.isNull }?.intValue ?: -1
            if (code != 0) {
                val msg = json.get("message")?.takeIf { !it.isNull }?.stringValue ?: "code=$code"
                Log.w(TAG, "换票失败：code=$code $msg")
                throw RuntimeException(friendlyExchangeError(code, msg))
            }
            return json.obj("data")
                ?: throw RuntimeException("考勤系统登录交换响应缺少 data")
        }
    }

    /**
     * 把服务端的原始报错换成用户能据以行动的话。
     *
     * 考勤按学生类型分两套部署，学校是逐步开通的：账号没被纳入本科生考勤时，
     * 网页端显示「当前系统没有您的用户信息或访问权限」，而接口这边回的是
     * `code=104 学生身份与本地数据不一致` 或干脆一个 500 —— 原样抛给用户，
     * 看起来像是我们把身份搞错了，其实是那边还没有这个人的数据。
     */
    private fun friendlyExchangeError(code: Int, msg: String): String = when {
        // 票据失效要排在 104 前面判：104 同时用于「身份不一致」和「浏览器绑定失效」，
        // 先判 104 会把一次普通的重试失败说成「学校还没给你开通」，把真正的首因盖掉。
        "绑定无效" in msg || "已失效" in msg ->
            "登录票据已失效，请退出后重新进入。"
        code == 104 || "身份" in msg && "不一致" in msg ->
            "学校的考勤系统里还没有你的数据（网页端同样显示「没有您的用户信息或访问权限」）。" +
                "这不是登录失败，等学校开通后即可使用。"
        code >= 500 || "暂时不可用" in msg ->
            "考勤系统暂时不可用（服务端 $code）。也可能是学校还没给你开通，可先在网页端确认。"
        else -> "考勤系统登录失败：$msg"
    }

    private fun followHandoff(handoffPath: String): CasResponse {
        val host = casUrlOrNull(baseUrl)?.host ?: HOST
        var url = requireNotNull(casUrlOrNull("https://$host$handoffPath"))
        repeat(MAX_HOPS) {
            val plain = casPlainUrl(url)
            if (plain.host.lowercase() !in HANDOFF_HOSTS || plain.isHttps && plain.port != 443) {
                throw RuntimeException("考勤系统 handoff 跳到了未知地址，请稍后重试")
            }
            if (!url.isHttps) url = url.casHttpsHost(url.host)
            val resp = client.casSingleHop(CasRequest(url.toString()))
            if (resp.code !in 300..399) return resp
            val location = resp.casUse { it.casHeader("Location") }
            if (location.isNullOrBlank()) throw RuntimeException("考勤系统 handoff 缺少跳转地址")
            val resolved = url.casResolve(location) ?: throw RuntimeException("考勤系统 handoff 跳转地址无效")
            url = normalizeRedirect(resolved)
        }
        throw RuntimeException("考勤系统 handoff 跳转次数过多")
    }

    private fun extractToken(body: String): String? {
        if (body.isBlank()) return null
        return try {
            val data = body.safeParseJsonObject().obj("data") ?: return null
            data.get("tokenValue")?.takeIf { !it.isNull }?.stringValue?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 把落地页里出现的内网 IP（202.117.22.36）改写回域名。
     *
     * 以前这里不管三七二十一都改写成门户 [HOST]，可这段代码在研究生直连
     * （[loginAt] 打 [GRADUATE_HOST]）时一样会跑到——把研究生的落地页硬改成门户
     * 域名，后面 [rememberBase] 就会把 base 定成门户，交换必然失败。改写目标
     * 优先用 [intendedHost]（调用方已经知道这一轮打的是哪个 host），只有两边都
     * 不知道时才退回门户（兼容原来的门户流程）。
     */
    private fun normalizeRedirect(url: CasUrl, intendedHost: String? = null): CasUrl {
        val fallbackHost = intendedHost ?: HOST
        var next = url
        if (next.host.equals(LEGACY_INTERNAL_HOST, ignoreCase = true)) {
            next = next.casHttpsHost(fallbackHost)
        }
        val service = next.casParameter("service") ?: return next
        if (LEGACY_INTERNAL_HOST !in service) return next
        val rewritten = service
            .replace("https://$LEGACY_INTERNAL_HOST", "https://$fallbackHost")
            .replace("http://$LEGACY_INTERNAL_HOST", "https://$fallbackHost")
        return next.casSetParameter("service", rewritten)
    }

    companion object {
        /** 门户，只负责认人和分流，不签业务令牌。 */
        const val HOST = "kq.xjtu.edu.cn"
        internal const val ROOT = "/sa"
        const val BASE_URL = "https://$HOST$ROOT"
        private const val LOGIN_PREFIX = "$ROOT/auth/cas/login/"
        private const val CONTEXT = "/auth/portal/context"
        private const val EXCHANGE = "/auth/cas/exchange"
        internal const val CONTEXT_PATH = "$ROOT$CONTEXT"
        internal const val EXCHANGE_PATH = "$ROOT$EXCHANGE"
        internal const val PORTAL_ENTRY = "${LOGIN_PREFIX}pc"

        /**
         * 门户的**通用**入口，不是 `student-pc`。
         *
         * 门户上请求 `student-pc` 会让 CAS 直接把票签给业务站的回调，可那个
         * `loginRequestId` 是门户签发的，拿到业务站去换，服务端找不到绑定，回 500
         * 「服务暂时不可用」。网页端从 `kq.xjtu.edu.cn/` 进来时跳的就是这个 `/pc`：
         * 落在门户自己的回调上，换回 `systemSelectionRequired`，再由业务站**另签**
         * 一个 requestId（见 [selectBusinessSystem]）。终端后缀由那一步按
         * `terminal`/`entryChannel` 自己拼。
         */
        const val LOGIN_URL = "https://$HOST$PORTAL_ENTRY"
        /** 业务站。scope BK / YJS 对应的域名是部署常量，门户前端同样写死。 */
        const val UNDERGRAD_HOST = "bk-kq.xjtu.edu.cn"
        const val GRADUATE_HOST = "yjs-kq.xjtu.edu.cn"
        private val HANDOFF_HOSTS = setOf(HOST, UNDERGRAD_HOST, GRADUATE_HOST, "login.xjtu.edu.cn")
        const val TOKEN_HEADER = "X-Business-Token"
        /** 网页端每个业务请求都带，缺了这一对头部服务端可能不认。 */
        const val SYSTEM_HEADER = "X-System"
        const val SYSTEM_VALUE = "WEB"

        internal fun isExpired(preview: String): Boolean {
            if (Regex("\"code\"\\s*:\\s*4001").containsMatchIn(preview)) return true
            return preview.contains("业务令牌") && (
                preview.contains("过期") || preview.contains("无效") || preview.contains("未登录")
            )
        }

        internal val headers = mapOf("Accept" to "application/json", SYSTEM_HEADER to SYSTEM_VALUE)

        internal fun exchangeRequest(base: String, loginRequestId: String, ticket: String): CasRequest {
            val payload = buildJsonObject {
                put("loginRequestId", loginRequestId)
                put("ticket", ticket)
            }
            return CasRequest("$base$EXCHANGE", headers, json = payload.toString())
        }

        internal fun terminalFor(terminal: String?, channel: String?): Terminal {
            val teacher = terminal.equals("TEACHER", true)
            val h5 = channel.equals("H5", true)
            return when {
                teacher && h5 -> Terminal.TEACHER_H5
                teacher -> Terminal.TEACHER_PC
                h5 -> Terminal.STUDENT_H5
                else -> Terminal.STUDENT_PC
            }
        }

        private val handoffs = setOf(Terminal.STUDENT_PC, Terminal.STUDENT_H5).map {
            "$ROOT/auth/cas/handoff/graduate-${it.target}"
        }

        internal fun isSafeHandoffPath(path: String) = path in handoffs

        internal fun isLandingPath(path: String): Boolean =
            path == "/" || path == "$ROOT/" || isSafeHandoffPath(path) ||
                Terminal.entries.any { path == it.loginPath || path == it.landingPath }

        /** 入口 URL：账号类型已知就直接打对应业务站的 `student-pc` 入口，未知则走门户通用入口。 */
        fun entryUrlFor(accountType: XJTULogin.AccountType?): String = when (accountType) {
            XJTULogin.AccountType.UNDERGRADUATE -> Terminal.STUDENT_PC.entry(UNDERGRAD_HOST)
            XJTULogin.AccountType.POSTGRADUATE -> Terminal.STUDENT_PC.entry(GRADUATE_HOST)
            null -> LOGIN_URL
        }
        private const val LEGACY_INTERNAL_HOST = "202.117.22.36"
        private const val MAX_HOPS = 8
    }
}
