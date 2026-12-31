// l10n-ignore-file
package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.toHex
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.requireObj
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.intValue
import com.xjtu.toolbox.util.booleanValue
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.auth.CasForm.extractAccountChoices
import com.xjtu.toolbox.auth.CasForm.extractAlertMessage
import com.xjtu.toolbox.auth.CasForm.extractExecutionValue
import com.xjtu.toolbox.auth.CasForm.extractHiddenInput
import com.xjtu.toolbox.auth.CasForm.extractMfaEnabled
import kotlin.jvm.JvmStatic
import kotlinx.io.IOException
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.stableDeviceFingerprintFields
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.UserFacingFailure

/**
 * 业务请求因认证失效且重认证失败时抛出。
 *
 * 调用方需捕获此异常，调用 `AppLoginState.handleAuthExpired(...)` 静默触发
 * 重新登录（含 MFA）；不要直接将 message 展示给用户。
 *
 * 父类型仍是 `IOException`（经 `:data` 的 `SessionExpiredException`）：站点层是按 IOException
 * 记「本次登录失败、进冷却」的，换父类型会改掉重认证的走向。`SessionExpiredFailure` 只用来认领文案
 * （见 :core 的 `error/FriendlyError.kt`）。
 */
class AuthExpiredException(
    siteName: String = "",
    message: String = if (siteName.isEmpty()) "登录态已失效" else "${siteName}登录态已失效",
    val failedLoginEpoch: Long? = null,
) : com.xjtu.toolbox.auth.SessionExpiredException(siteName, message)

/**
 * 静默登录撞上短信验证。
 *
 * 后台预热、首页刷新、屁岱的工具调用都走静默路径：**绝不在用户没意识到的情况下发短信**。
 * 撞上就抛这个，交回用户下次主动进入对应功能时处理。
 * 独立成类而不是塞进 IOException 的 message，是为了让调用方能据此给出准确提示，
 * 而不是把"要验证码"和"网络抖动"混成一句"登录失败"。
 *
 * [UserFacingFailure]：它的 message 就是给用户看的中文短句，界面原样显示。
 */
class MfaRequiredException(val siteName: String) :
    IOException("$siteName 需要短信验证码"), UserFacingFailure, com.xjtu.toolbox.error.SiteAuthenticationDeferred

/**
 * postLogin/SSO 路径上遇到 CAS 「Safety Verify」二次安全验证页面时抛出。
 *
 * 触发场景：
 * - JWXT (`client_id=1675`) OAuth2 授权链路被 CAS 强制二次手机验证（probe 实证：
 *   webvpn session 已建立、TGC 已下发，访问 jwxt 仍触发此页）。
 * - 其他高敏感 OAuth client 也可能命中（如 `org.xjtu` 部分 appId）。
 *
 * 调用方约定：`XJTULogin` 状态机会在 `init` SSO 与 `processLoginResponse → postLogin`
 * 调用上 try-catch 该异常，转 `LoginState.REQUIRE_MFA` 让 UI 弹出验证码对话框，
 * 用户输入后 `MFAContext.verifyCode()` 自动 POST 隐藏表单回 `response.casUrl`，
 * 完成 CAS 二次校验。**业务子类禁止吞掉此异常。**
 */
class SafetyVerifyRequiredException(
    val response: CasResponse,
    val responseBody: String,
) : RuntimeException("CAS Safety Verify required")

/**
 * 登录状态枚举
 */
enum class LoginState {
    REQUIRE_MFA,            // 需要 MFA 两步验证
    REQUIRE_CAPTCHA,        // 需要验证码
    SUCCESS,                // 登录成功
    FAIL,                   // 登录失败
    REQUIRE_ACCOUNT_CHOICE  // 需要选择账户（本科/研究生）
}

/**
 * 两步验证流程类型
 * - MFA_DETECT：旧式，登录前主动检测（POST /cas/mfa/detect → state），手机号/验证码接口路径用 /cas/mfa/...
 * - SAFETY_VERIFY：2026-05 新版「Safety Verify」二次认证页面（任意请求都可能返回），手机号/验证码接口路径用 /cas/sec/...，
 *   验证完成后需把 secState/execution/_eventId/geolocation/fpVisitorId/submit 提交回触发该页面的原始 URL
 */
enum class MFAFlow(val pathSegment: String) {
    MFA_DETECT("mfa"),
    SAFETY_VERIFY("sec");

    internal val phonePath get() = "/cas/$pathSegment/initByType/securephone"
}

/** 同一份 CAS 请求定义用于发起认证和检查受限会话的跳转、表单。 */
internal enum class CasEndpoint(val path: String, val acceptsBody: Boolean = false) {
    LOGIN(XJTULogin.LOGIN_PATH, true),
    DETECT("/cas/mfa/detect", true),
    AUTHORIZE("/cas/oauth2.0/authorize", true),
    SEND("/attest/api/guard/securephone/send", true),
    VERIFY("/attest/api/guard/securephone/valid", true),
    PUBLIC_KEY("/cas/jwt/publicKey"),
    CALLBACK("/cas/oauth2.0/callbackAuthorize");

    val url get() = "https://${XJTULogin.CAS_HOST}$path"

    companion object {
        fun accepts(path: String, post: Boolean): Boolean {
            if (path == "${LOGIN.path}/") return true
            return entries.any { it.path == path && (!post || it.acceptsBody) } ||
                (!post && MFAFlow.entries.any { it.phonePath == path })
        }
    }
}

/**
 * 登录结果
 */
data class LoginResult(
    val state: LoginState,
    val message: String = "",
    val session: CasClient? = null,
    val mfaContext: MFAContext? = null,
    val accountChoices: List<AccountChoice>? = null,
    /**
     * 统一认证明确拒绝了这组账号密码（它自己回 401，或页面提示用户名/密码错）。
     * 上层据此触发全局「密码已失效」熔断；只认这个标记，不从 [message] 里猜——
     * 跳转链末端的业务站回 401、选身份失败这些都不是密码问题。
     */
    val credentialRejected: Boolean = false,
)

data class AccountChoice(
    val name: String,
    val label: String
)

/**
 * MFA 两步验证上下文。
 *
 * 上游 XJTUToolBox（Python）于 2026-05 新增 SAFETY_VERIFY 流程：任意业务请求都可能被 CAS
 * 拦截到「Safety Verify」二次认证页面，页面中含 `secState/execution/_eventId/submit` 隐藏字段；
 * 验证完成后，必须把这些字段 POST 回触发该页面的「原 URL」（即 safety_response.url），
 * 而不是构造一个 cas/login?service= 链接（旧实现的错误来源）。
 *
 * @param flow 区分 MFA_DETECT（登录前主动 detect）与 SAFETY_VERIFY（任意页面拦截）
 * @param state 用于 initByType/securephone 查询的 state（detect 返回 / Safety 页面 secState）
 * @param safetyTriggerUrl 触发 Safety Verify 页面的原始 URL（仅 SAFETY_VERIFY 流程需要）
 */
class MFAContext(
    private val login: XJTULogin,
    val state: String,
    val required: Boolean = true,
    val flow: MFAFlow = MFAFlow.MFA_DETECT
) {
    var gid: String? = null
    private var phoneNumber: String? = null

    /** Safety Verify 页面中提取的 secState（最终免密提交用） */
    var secState: String? = null
    /** Safety Verify 页面中的 execution */
    var mfaExecution: String? = null
    /** Safety Verify 页面中的 _eventId，默认 submit */
    var safetyEventId: String = "submit"
    /** Safety Verify 页面中的 submit value，默认 Login1 */
    var safetySubmitValue: String = "Login1"
    /** 触发 Safety Verify 页面的原始请求 URL（POST 完成提交回该 URL） */
    var safetyTriggerUrl: String? = null

    /**
     * 获取绑定的手机号（中间四位屏蔽）。
     * 路径按 flow 切换：MFA_DETECT → /cas/mfa/...，SAFETY_VERIFY → /cas/sec/...
     */
    fun getPhoneNumber(): String {
        phoneNumber?.let { return it }

        val queryState = secState ?: state
        val url = "https://${XJTULogin.CAS_HOST}${flow.phonePath}?state=$queryState"
        val request = CasRequest(url)

        val response = login.client.casCall(request)
        val json = response.casText().safeParseJsonObject()
        if (json.get("code").intValue == 0) {
            val data = json.requireObj("data")
            gid = data.get("gid").stringValue
            phoneNumber = data.get("securePhone").stringValue
            return phoneNumber!!
        } else {
            throw RuntimeException("获取手机号失败: ${json.get("message")?.stringValue ?: "未知错误"}")
        }
    }

    /** 发送验证码到手机 */
    fun sendVerifyCode(): String {
        val phone = getPhoneNumber()
        val json = buildJsonObject { put("gid", gid) }.toString()
        val request = CasRequest(CasEndpoint.SEND.url, json = json)

        val response = login.client.casCall(request)
        val result = response.casText().safeParseJsonObject()
        if (result.get("code").intValue == 0) {
            return phone
        } else {
            throw RuntimeException(result.get("message").stringValue)
        }
    }

    /**
     * 验证手机验证码。
     * - MFA_DETECT：仅校验 code，登录主流程会继续 POST 登录表单。
     * - SAFETY_VERIFY：校验 code 通过后，立即把 Safety 表单 POST 回触发该页的原 URL，让 CAS 完成跳转/下发 TGC。
     */
    fun verifyCode(code: String) {
        if (gid == null) throw RuntimeException("必须先发送验证码")

        val json = buildJsonObject { put("gid", gid); put("code", code) }.toString()
        val request = CasRequest(CasEndpoint.VERIFY.url, json = json)

        val response = login.client.casCall(request)
        val result = response.casText().safeParseJsonObject()
        if (result.get("code").intValue != 0) {
            throw RuntimeException(result.get("message").stringValue)
        }
        // status 字段进一步确认
        result.obj("data")?.get("status")?.stringValue?.let { status ->
            if (status != "2") {
                throw RuntimeException(result.get("message")?.stringValue ?: "验证码验证失败")
            }
        }

        // SAFETY_VERIFY 流程：完成 secState 表单回提，让 CAS 跳转到原业务 URL 并下发 TGC
        if (flow == MFAFlow.SAFETY_VERIFY) {
            val secStateVal = secState ?: return
            val mfaExec = mfaExecution ?: return
            val triggerUrl = safetyTriggerUrl
                ?: run {
                    // 兜底（不应走到这里）：构造 cas/login?service=...
                    val encodedService = casUrlEncoded(login.serviceUrl.ifEmpty { "https://webvpn.xjtu.edu.cn" })
                    "${CasEndpoint.LOGIN.url}?service=$encodedService"
                }

            val formBody = listOf(
                "secState" to secStateVal,
                "execution" to mfaExec,
                "_eventId" to safetyEventId,
                "geolocation" to "",
                "fpVisitorId" to login.fpVisitorId,
                "submit" to safetySubmitValue,
            )

            if (!isCampusTriggerUrl(triggerUrl)) {
                throw IOException("二次认证地址无效")
            }
            val secRequest = CasRequest(triggerUrl, headers = mapOf("Referer" to triggerUrl), form = formBody)

            val secResponse = login.client.casCall(secRequest)
            // 缓存最终响应，供 XJTULogin.consumeSafetyVerifyFinalResponse() 读取
            login.lastSafetyVerifyResponse = secResponse
        }
    }

    private fun isCampusTriggerUrl(raw: String): Boolean {
        val target = casUrlOrNull(raw)?.let(::casPlainUrl) ?: return false
        if (!target.isHttps) return false
        return target.host.equals("xjtu.edu.cn", ignoreCase = true) ||
            target.host.endsWith(".xjtu.edu.cn", ignoreCase = true)
    }
}

/**
 * 西安交通大学统一身份认证登录
 * 适用于 2025 年 7 月 17 日后的新认证系统 (login.xjtu.edu.cn)
 */
open class XJTULogin(
    loginUrl: String,
    existingClient: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
    cookieJar: CasCookieJar? = null,
    /** 密码提交落点是否强制 https（CodeRabbit 六轮）：插件站点入口可由清单指定，开启后降级重定向 fail-closed。 */
    private val requireHttpsCredentials: Boolean = false,
    private val allowExistingSession: Boolean = true,
) {
    val client: CasClient = casClient(existingClient, cookieJar, requireHttpsCredentials, ::isLanding)

    /**
     * 这一跳是不是登录的落地页、而且凭证已经在网址里（默认都不是）。是的话登录停在这里，不去加载那一页：
     * 移动教务的落地页会整页卡住几十秒，凭证（`token=`）却早在跳过去的网址里了。
     * 在构造客户端时就会被拦截器引用，子类实现里不能用自己的字段。
     */
    protected open fun isLanding(url: CasUrl): Boolean = false

    // 登录提交的 URL
    private var postUrl: String = ""

    val finalUrl: String
        get() = postUrl

    // CAS 认证的目标 Service URL（MFA 完成后获取 TGC 所需）
    internal var serviceUrl: String = ""

    // CAS execution 字段（防 CSRF）
    private var executionInput: String = ""

    /** 入口页打开过没有，见 [open]。 */
    private var opened = false
    private val entryUrl = loginUrl
    private val sharedClient = existingClient

    // 设备指纹 ID（公开以便跨系统复用，减少 MFA 触发）
    val fpVisitorId: String = visitorId ?: generateFpVisitorId()

    // 是否启用 MFA
    private var mfaEnabled: Boolean = true

    // 登录失败次数（决定是否需要验证码）
    private var failCount: Int = 0

    // RSA 公钥（从服务器获取或从缓存加载）
    private var rsaPublicKey: String? = cachedRsaKey

    // 是否已登录
    var hasLogin: Boolean = false
        private set

    /**
     * init 阶段 SSO 尝试遇到非表单错误页（如目标服务 404/5xx）时的错误信息。
     * 非空时 [login] 应直接返回 FAIL，不再尝试走"输入账号密码"的正常登录流程
     * ——真实原因是目标服务不可达，跟账密无关，硬走密码流程只会误触发风控。
     */
    private var ssoErrorMessage: String? = null

    /**
     * init 阶段免密已经走通、但 [postLogin] 没能进站时的异常，[login] 原样抛出。
     * 统一认证那边已经认了人，再提交密码换不来别的；postUrl 此时停在业务站上，往那里
     * POST 只会把加密后的密码送给业务站。
     */
    private var ssoFailure: Exception? = null

    // MFA 上下文
    var mfaContext: MFAContext? = null
        private set

    /** 用户没有在等的登录。账号要短信验证时不提交密码，见 [CasGate.withCredentialPost]。 */
    internal var background: Boolean = false

    // 登录凭据
    private var username: String? = null
    private var encryptedPassword: String? = null
    private var jcaptcha: String = ""

    /** 明文密码（仅内存，供子类对旧 CAS 服务认证） */
    protected var rawPassword: String? = null
        private set

    private var chooseAccountBody: String? = null
    private var pendingInitialAccountChoices: List<AccountChoice>? = null

    /** 最近一次 postLogin 调用前的 response body（供子类在 postLogin 中使用） */
    protected var lastResponseBody: String = ""

    /**
     * SAFETY_VERIFY 流程在 verifyCode() 提交 secState 表单后缓存的最终响应。
     * 下一次 login() 调用会消费该响应代替 loginResponse 走后续验证/账户选择/成功判定。
     */
    internal var lastSafetyVerifyResponse: CasResponse? = null

    /**
     * 打开入口页：TGC 还在就免密走完并调 [postLogin]，否则停在登录表单上等 [login] 提交。
     * 由第一次 [login] 触发而不放在构造里：postLogin 是子类的，构造期间子类字段都还没初始化。
     */
    private fun open(loginUrl: String, existingClient: CasClient?) {
        val TAG = "XJTULogin"

        // 访问登录页面，获取 postUrl 和 execution
        val request = CasRequest(loginUrl)

        val response = client.casCall(request)
        val responseBody = response.casText()
        postUrl = response.casUrl.toString()
        serviceUrl = runCatching { casService(loginUrl) }.getOrDefault("")

        Log.d(TAG, "init: responseBodyLen=${responseBody.length}")
        if (response.code >= 400) {
            response.logErrorChain(TAG, loginUrl.redactUrl())
        }

        // 提取 execution value（如果页面是登录表单）
        executionInput = extractExecutionValue(responseBody)

        // 关键：Safety Verify 页面**也**含 `<input name="execution">`，仅靠 executionInput 判断不出来。
        // 必须用 title + secState 字段联合判定（与 upstream `is_safety_verify_page` 一致）。
        val initialSafetyVerify = isSafetyVerifyPage(responseBody)
        val initialChoices = if (initialSafetyVerify) emptyList() else extractAccountChoices(responseBody)

        Log.d(TAG, "init: executionInput.isEmpty()=${executionInput.isEmpty()}, initialSafetyVerify=$initialSafetyVerify, initialChoices=${initialChoices.size}, existingClient=${existingClient != null}")

        when {
            initialSafetyVerify -> {
                // 入口页面直接就是 Safety Verify（webvpn session 已建立，CAS 跳转 OAuth2 1675 时强制二次认证）。
                // 跳过"正常登录"流程：标记 mfaContext，由主 login() 返回 REQUIRE_MFA，弹 MFA dialog。
                Log.w(TAG, "init: initial response is SAFETY_VERIFY page (bodyLen=${responseBody.length}), capturing context")
                hasLogin = false
                mfaEnabled = false
                captureSafetyVerify(response, responseBody)
            }
            initialChoices.isNotEmpty() && response.code < 400 -> {
                // 多身份账户（如本研切换）在免密 SSO 时可能直接停在选择身份页，不能误当成账密页或直接调 postLogin
                Log.w(TAG, "init: initial response requires account choice (${initialChoices.size})")
                chooseAccountBody = responseBody
                pendingInitialAccountChoices = initialChoices
                hasLogin = false
                mfaEnabled = false
            }
            executionInput.isEmpty() && existingClient != null -> {
                // 必须校验 response.code < 400——"无登录表单"不等于"跳转成功"：目标服务
                // 域名不可达/挂了时同样会返回一个无表单的 404/5xx 错误页，若不check状态码，
                // 会被误判为 SSO 成功，postUrl（即这个错误页地址）会被当作登录终点返回给
                // 上层（如 WebView 直接加载这个 404 页面）。
                if (response.code < 400) {
                    runSsoPostLogin(response, responseBody)
                } else {
                    ssoErrorMessage = "目标服务返回错误，可能暂时不可用"
                }
            }
            executionInput.isNotEmpty() -> {
                // 正常登录页面，需要用户输入凭据
                mfaEnabled = extractMfaEnabled(responseBody)
                Log.d(TAG, "init: Normal login page, mfaEnabled=$mfaEnabled")
            }
        }
    }

    private fun runSsoPostLogin(response: CasResponse, responseBody: String) {
        val TAG = "XJTULogin"
        hasLogin = true
        mfaEnabled = false
        try {
            lastResponseBody = responseBody
            postLogin(response)
            Log.d(TAG, "init: SSO postLogin success")
        } catch (e: SafetyVerifyRequiredException) {
            // SSO 路径上撞 Safety Verify：把页面字段写入 mfaContext，由后续 login() 触发 REQUIRE_MFA
            Log.w(TAG, "init: SSO postLogin hit SAFETY_VERIFY, capturing context")
            hasLogin = false
            captureSafetyVerify(e.response, e.responseBody)
        } catch (e: Exception) {
            hasLogin = false
            ssoFailure = e
            // 停在哪一页要记下来：多半是学校换了跳转的写法，只看报错猜不出来
            Log.w(TAG, "免密走完了但没拿到凭证，停在 ${landingTrail(response)}")
            Log.e(TAG, "init: SSO postLogin failed", e)
        }
    }

    /**
     * 是否需要验证码
     */
    fun isShowCaptcha(): Boolean = failCount >= 3

    /**
     * 执行登录（状态机驱动）
     */
    fun login(
        username: String? = null,
        password: String? = null,
        jcaptcha: String = "",
        accountType: AccountType = AccountType.POSTGRADUATE,
        trustAgent: Boolean = true
    ): LoginResult {
        if (!opened) {
            opened = true
            open(entryUrl, sharedClient.takeIf { allowExistingSession })
        }

        // 保存凭据（即使已通过 SSO 登录也要存储，供后续 reAuth 使用）
        if (username != null && password != null) {
            this.username = username
            this.encryptedPassword = encryptPassword(password)
            this.rawPassword = password
            this.jcaptcha = jcaptcha
        }

        resolvePendingLoginState(accountType, trustAgent)?.let { return it }

        if (this.username == null || this.encryptedPassword == null) {
            return LoginResult(LoginState.FAIL, "请提供用户名和密码")
        }

        // 验证码检查
        if (isShowCaptcha() && jcaptcha.isEmpty() && this.jcaptcha.isEmpty()) {
            return LoginResult(LoginState.REQUIRE_CAPTCHA)
        }

        // ── 消费 SAFETY_VERIFY 最终提交响应（如果有）──
        // 调用者（UI/AppLoginState）在 mfa.verifyCode() 后会再调 login() 推进状态机；
        // 此时如果是 Safety Verify 流程，verifyCode 已提交表单到原 URL，响应被缓存于 lastSafetyVerifyResponse，
        // 这里直接拿这份响应走成功/账户选择/错误处理流程，避免重复 POST 登录。
        lastSafetyVerifyResponse?.let { safetyResp ->
            lastSafetyVerifyResponse = null
            val body = try { safetyResp.casText() } catch (_: Exception) { "" }
            return processLoginResponse(safetyResp, body)
        }

        // 密码只交给统一认证。postUrl 是 init 跟完跳转的落点，不在统一认证上就说明没有登录表单。
        // requireHttpsCredentials 时只认 https 的 CAS（CodeRabbit 六轮）：强制凭据提交路径全程 HTTPS。
        val postTarget = casUrlOrNull(postUrl)?.takeIf { !requireHttpsCredentials || it.isHttps }
        if (postTarget?.let(::casPath) == null) {
            Log.w("XJTULogin", "没有打开登录页，停在 ${casUrlOrNull(postUrl)?.let(::landingShape) ?: "空"}")
            return LoginResult(LoginState.FAIL, "没有打开统一认证登录页，请稍后重试")
        }

        // MFA 检测
        var detectedInThisFlow = false
        if (mfaEnabled && !hasLogin && (mfaContext == null || !mfaContext!!.required)) {
            Log.d("XJTULogin", "login: MFA detect starting")
            val formBody = listOf(
                "username" to this.username!!,
                "password" to this.encryptedPassword!!,
                "fpVisitorId" to fpVisitorId,
            )

            val request = CasRequest(CasEndpoint.DETECT.url, headers = mapOf("Referer" to postUrl), form = formBody)

            // mfa/detect 携带密码，同样计入风控闸门。结果在闸门里就读完，排在后面的后台登录才看得到
            val need = CasGate.withCredentialPost(submittedCredential(), client = client, background = background) {
                val data = try {
                    client.casCall(request).casText().safeParseJsonObject()
                        .requireObj("data")
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    Log.e("XJTULogin", "login: MFA detect parse error", e)
                    throw RuntimeException("登录验证检测返回了异常数据，请稍后重试", e)
                }
                val required = data.get("need").booleanValue
                mfaContext = MFAContext(this, data.get("state").stringValue, required)
                if (required) markVerificationRequired()
                required
            }
            detectedInThisFlow = true

            if (need) {
                return LoginResult(LoginState.REQUIRE_MFA, mfaContext = mfaContext)
            }
        }

        // 构造登录表单
        val mfaState = mfaContext?.state ?: ""
        val trustAgentStr = if (mfaContext?.required == true) {
            if (trustAgent) "true" else "false"
        } else ""

        val formBody = listOf(
            "username" to this.username!!,
            "password" to this.encryptedPassword!!,
            "execution" to executionInput,
            "_eventId" to "submit",
            "submit1" to "Login1",
            "fpVisitorId" to fpVisitorId,
            "captcha" to this.jcaptcha,
            "currentMenu" to "1",
            "failN" to failCount.toString(),
            "mfaState" to mfaState,
            "geolocation" to "",
            "trustAgent" to trustAgentStr,
        )

        val request = CasRequest(postUrl, form = formBody)

        // 使用原始 client（自动重定向）。凭据 POST 经 CasGate 全局串行 + 限频，防风控。
        // 刚在本次 login() 内做过 mfa/detect 时，登录 POST 属于同一流程，免去重复间隔平滑。
        val (loginResponse, loginBody) = CasGate.withCredentialPost(
            submittedCredential(), sameFlow = detectedInThisFlow, client = client, background = background,
        ) {
            val response = client.casCall(request)
            val body = response.casText()
            if (response.code == 200 && isSafetyVerifyPage(body)) markVerificationRequired()
            response to body
        }

        return processLoginResponse(loginResponse, loginBody)
    }

    private fun resolvePendingLoginState(
        accountType: AccountType,
        trustAgent: Boolean,
    ): LoginResult? {
        pendingInitialAccountChoices?.let { choices ->
            pendingInitialAccountChoices = null
            return LoginResult(LoginState.REQUIRE_ACCOUNT_CHOICE, accountChoices = choices)
        }

        // 如果需要选择账户
        chooseAccountBody?.let {
            return finishAccountChoice(accountType, trustAgent)
        }

        // init 阶段 SSO 尝试撞到非表单错误页（如目标服务 404/5xx）：直接返回 FAIL，
        // 不走下面"输入账号密码"的正常登录流程——那是给账密表单场景设计的，此处的
        // 失败原因是目标服务不可达，跟账密无关。
        ssoErrorMessage?.let { msg ->
            return LoginResult(LoginState.FAIL, msg)
        }
        // 包成 IOException：这是 SSO 跳转没走完，不是登录被拒，站点层照常记登录失败、进冷却
        ssoFailure?.let { throw it as? IOException ?: IOException(it.message ?: "登录没有完成，请稍后重试", it) }

        // ── 挂起的 SAFETY_VERIFY：init SSO 阶段 postLogin 撞到 Safety Verify 时已把
        //    mfaContext 写好但 hasLogin=false。此时 lastSafetyVerifyResponse 还未填，
        //    需要返回 REQUIRE_MFA 让 UI 弹验证码、verifyCode() 提交表单后再次进入主流程。
        val pendingSafety = mfaContext
        if (!hasLogin && pendingSafety != null
            && pendingSafety.flow == MFAFlow.SAFETY_VERIFY
            && pendingSafety.safetyTriggerUrl != null
            && lastSafetyVerifyResponse == null) {
            Log.d("XJTULogin", "login: pending SAFETY_VERIFY context, requesting MFA")
            // 免密那一步撞上时还没存凭据，不知道是哪个账号，到这里才记得上
            markVerificationRequired()
            return LoginResult(LoginState.REQUIRE_MFA, mfaContext = pendingSafety)
        }

        if (hasLogin) {
            return LoginResult(LoginState.SUCCESS, "SSO 自动认证成功", session = client)
        }
        return null
    }

    /**
     * 处理登录返回响应（无论来自初始表单提交，还是 Safety Verify 提交）。
     * 根据响应 HTML/HTTP code 识别错误提示、Safety Verify 页面、账户选择页面与成功。
     */
    private fun processLoginResponse(
        loginResponse: CasResponse,
        loginBody: String,
    ): LoginResult {
        if (loginResponse.code == 401) {
            // 客户端跟随重定向：只有落在统一认证自己身上的 401 才是密码错；
            // 落在业务站上的 401 是那个站没认这次登录，和密码无关
            // 经网关时主机是 webvpn，按解出的原地址认（casPath 两种都认）
            if (casPath(loginResponse.casUrl) != null) {
                failCount++
                CasGate.recordFailure()
                submittedCredential()?.let { (u, p) -> CasGate.markRejected(u, p) }
                return LoginResult(LoginState.FAIL, "用户名或密码错误", credentialRejected = true)
            }
            return LoginResult(LoginState.FAIL, "登录后跳转的站点拒绝了访问（HTTP 401），稍后再试")
        }

        val alertMessage = extractAlertMessage(loginBody)
        if (alertMessage != null) {
            failCount++
            CasGate.recordFailure()
            val rejected = isCredentialAlert(alertMessage)
            if (rejected) submittedCredential()?.let { (u, p) -> CasGate.markRejected(u, p) }
            return LoginResult(LoginState.FAIL, "登录失败: $alertMessage", credentialRejected = rejected)
        }

        // ── 检测 Safety Verify / MFA 二验页面 ──
        // 页面中含 <input name="secState" value="..."/> 与新 execution；SAFETY_VERIFY 流程走 /cas/sec/...。
        captureSafetyVerify(loginResponse, loginBody)?.let { return it }

        failCount = 0
        CasGate.recordSuccess(username, background)
        hasLogin = true

        // 检查是否需要选择账户
        val choices = extractAccountChoices(loginBody)
        if (choices.isNotEmpty()) {
            chooseAccountBody = loginBody
            hasLogin = false
            return LoginResult(
                LoginState.REQUIRE_ACCOUNT_CHOICE,
                accountChoices = choices
            )
        }

        lastResponseBody = loginBody
        // postLogin 可能在 SSO 回访目标域时再次撞上 Safety Verify（JWXT 高敏感 OAuth client 已实证）。
        // 子类抛 SafetyVerifyRequiredException，状态机在此捕获后转 REQUIRE_MFA。
        try {
            postLogin(loginResponse)
        } catch (e: SafetyVerifyRequiredException) {
            Log.d("XJTULogin", "processLoginResponse: postLogin triggered SAFETY_VERIFY")
            captureSafetyVerify(e.response, e.responseBody)?.let { return it }
            // 解析失败兜底（不应该发生）：退化为 FAIL，避免误报 SUCCESS
            hasLogin = false
            return LoginResult(LoginState.FAIL, "二次认证页面解析失败")
        } catch (e: Exception) {
            Log.w("XJTULogin", "密码通过了但没进到业务系统，停在 ${landingTrail(loginResponse)}")
            throw e
        }
        return LoginResult(LoginState.SUCCESS, session = client)
    }

    /**
     * 把响应识别为 CAS Safety Verify 页时，构造 mfaContext 并返回 REQUIRE_MFA。
     * 若响应不是 Safety Verify 页或字段缺失则返回 null（调用方继续走原路径）。
     *
     * 副作用：mfaContext 写入 SAFETY_VERIFY 上下文；hasLogin 置 false。
     */
    private fun captureSafetyVerify(response: CasResponse, body: String): LoginResult? {
        if (response.code != 200 || !isSafetyVerifyPage(body)) return null
        val secStateValue = extractHiddenInput(body, "secState")
        val mfaExecValue = extractHiddenInput(body, "execution")
        if (secStateValue.isEmpty() || mfaExecValue.isEmpty()) {
            Log.w("XJTULogin", "captureSafetyVerify: 页面缺 secState/execution，跳过")
            return null
        }
        val triggerUrl = response.casUrl.toString()
        val eventIdValue = extractHiddenInput(body, "_eventId").ifEmpty { "submit" }
        val submitValue = extractHiddenInput(body, "submit").ifEmpty { "Login1" }
        mfaContext = MFAContext(this, secStateValue, required = true, flow = MFAFlow.SAFETY_VERIFY).also {
            it.secState = secStateValue
            it.mfaExecution = mfaExecValue
            it.safetyTriggerUrl = triggerUrl
            it.safetyEventId = eventIdValue
            it.safetySubmitValue = submitValue
        }
        markVerificationRequired()
        hasLogin = false
        return LoginResult(LoginState.REQUIRE_MFA, mfaContext = mfaContext)
    }

    /**
     * 完成账户选择
     */
    private fun finishAccountChoice(
        accountType: AccountType,
        trustAgent: Boolean = true
    ): LoginResult {
        val body = chooseAccountBody ?: throw RuntimeException("不需要选择账户")
        val choices = extractAccountChoices(body)

        val selectedLabel = when (accountType) {
            AccountType.UNDERGRADUATE -> choices.find { "本科" in it.name }?.label
            AccountType.POSTGRADUATE -> choices.find { "研究" in it.name }?.label
        } ?: throw RuntimeException("未找到匹配的账户类型")

        val trustAgentStr = if (mfaContext?.required == true) {
            if (trustAgent) "true" else "false"
        } else ""

        val execution = extractExecutionValue(body)

        val formBody = listOf(
            "execution" to execution,
            "_eventId" to "submit",
            "geolocation" to "",
            "fpVisitorId" to fpVisitorId,
            "trustAgent" to trustAgentStr,
            "username" to selectedLabel,
            "useDefault" to "false",
        )

        val request = CasRequest(CasEndpoint.LOGIN.url, form = formBody)

        val response = client.casCall(request)
        val responseBody = response.casText()
        chooseAccountBody = null
        // 选完身份的响应和首次登录一样要验：报错提示 / Safety Verify 二验 / 非 2xx 都不能当成功。
        // 非 2xx（含跳转到业务站后的 401）是选身份这一步没成，不是密码错，不置 credentialRejected。
        if (response.code !in 200..299) {
            hasLogin = false
            return LoginResult(LoginState.FAIL, "选择身份失败（HTTP ${response.code}）")
        }
        val result = processLoginResponse(response, responseBody)
        if (result.state == LoginState.REQUIRE_ACCOUNT_CHOICE) {
            // 选完又回到选择页：说明所选身份没被接受，别让调用方无限重选
            chooseAccountBody = null
            hasLogin = false
            return LoginResult(LoginState.FAIL, "选择身份失败，请重试")
        }
        return result
    }

    /**
     * 登录后钩子，子类可重写以注入自定义 Token/Header
     */
    open fun postLogin(response: CasResponse) {
        // 默认不做任何处理，子类可重写
    }

    /**
     * 使用已存储的凭据对指定 service 重新进行 CAS 认证
     * 用于子类在会话过期时自动重新登录（如 JWT token 过期）
     * @param serviceUrl CAS service 参数（认证成功后的回调地址）
     * @return Pair(responseBody, finalUrl)，或 null 表示无法重新认证
     */
    protected fun casAuthenticate(serviceUrl: String): Pair<String, String>? {
        // 凭据只在 TGC 过期、要重新提交密码时才用得上：免密（init 阶段 SSO）走到子类 postLogin 时
        // 凭据还没存下（见 [login]），这时 TGC 有效，照样能跳到 service，不能一上来就判无凭据
        val casUrl = "${CasEndpoint.LOGIN.url}?service=${
            casUrlEncoded(serviceUrl)
        }"
        val casResp = client.casCall(CasRequest(casUrl))
        val casBody = casResp.casText()
        val casFinalUrl = casResp.casUrl.toString()

        val execution = extractExecutionValue(casBody)
        if (execution.isEmpty() || casPath(casResp.casUrl) == null) {
            // 没停在统一认证的登录页 → SSO 可能已直接成功（重定向到了 service）；
            // 业务站页面碰巧有 execution 字段也不能往那里交密码
            Log.d("XJTULogin", "casAuthenticate: no execution → SSO redirect OK")
            return Pair(casBody, casFinalUrl)
        }

        if (username == null || encryptedPassword == null) {
            Log.w("XJTULogin", "casAuthenticate: TGC expired and no stored credentials")
            return null
        }
        // CAS 显示了登录页（TGC 过期），用存储凭据重新认证。
        // 经 CasGate：密码熔断中 / 退避期内直接拒绝，避免后台保活反复撞认证接口。
        Log.d("XJTULogin", "casAuthenticate: TGC expired, re-posting credentials")
        val formBody = listOf(
            "username" to username!!,
            "password" to encryptedPassword!!,
            "execution" to execution,
            "_eventId" to "submit",
            "submit1" to "Login1",
            "fpVisitorId" to fpVisitorId,
            "currentMenu" to "1",
            "failN" to "0",
            "mfaState" to "",
            "geolocation" to "",
        )
        val (loginResp, loginBody) = try {
            CasGate.withCredentialPost(submittedCredential(), client = client, background = background) {
                val response = client.casCall(CasRequest(casResp.casUrl.toString(), form = formBody))
                val body = response.casText()
                if (body.contains(SEC_STATE_FIELD)) markVerificationRequired()
                response to body
            }
        } catch (e: CasGate.ThrottledException) {
            Log.w("XJTULogin", "casAuthenticate: throttled by CasGate: ${e.message}")
            return null
        }
        val loginFinalUrl = loginResp.casUrl.toString()
        // 检测 MFA 页面：若返回含 secState 则说明 TGC 过期后重新登录触发了 MFA，
        // 静默重认证无法处理 MFA，返回 null 让调用方回退到完整登录流程
        if (loginBody.contains(SEC_STATE_FIELD)) {
            Log.w("XJTULogin", "casAuthenticate: MFA triggered during re-auth, cannot proceed silently")
            if (background) throw CasGate.VerificationRequiredException()
            return null
        }
        // 仍停留在 CAS 登录页 → 凭据被拒，计入失败退避；否则视为成功
        // 用 casPath 认：经 WebVPN 网关时地址是 webvpn.xjtu.edu.cn/…，明文主机名认不出，会把被拒记成成功
        if (extractExecutionValue(loginBody).isNotEmpty() && casPath(loginResp.casUrl) != null) {
            CasGate.recordFailure()
        } else {
            CasGate.recordSuccess(username, background)
        }
        return Pair(loginBody, loginFinalUrl)
    }

    /** 获取当前 RSA 公钥（供缓存用） */
    fun getRsaPublicKey(): String? = rsaPublicKey

    /**
     * 从服务器获取 RSA 公钥
     */
    private fun fetchRsaPublicKeyFromServer(): String {
        val request = CasRequest(CasEndpoint.PUBLIC_KEY.url, headers = mapOf("Referer" to postUrl))
        val response = client.casCall(request)
        val body = response.casText()
        // 检测 HTML 错误页面 / 非 PEM 响应
        if (body.contains("<html", ignoreCase = true) || body.contains("<HTML", ignoreCase = true)) {
            throw IOException("RSA 公钥接口返回 HTML 错误页面，可能是网络代理拦截")
        }
        return body
    }

    /** 只在缓存公钥不可用时刷新一次，外部指定的公钥不替换。 */
    fun encryptPassword(password: String, publicKeyStr: String? = null): String {
        val key = publicKeyStr ?: rsaPublicKey ?: fetchRsaPublicKeyFromServer().also { rsaPublicKey = it }
        return try {
            casEncryptPassword(key, password)
        } catch (invalid: CasKeyException) {
            if (publicKeyStr != null) throw invalid
            rsaPublicKey = null
            val newKey = fetchRsaPublicKeyFromServer().also { rsaPublicKey = it }
            casEncryptPassword(newKey, password)
        }
    }

    /**
     * 生成设备指纹 ID（兜底用）。
     *
     * 正常路径下 [fpVisitorId] 由外部传入 [AppLoginState.ensureStableFpVisitorId] 派生的稳定值
     * （ANDROID_ID + 机型 + 账号）；此函数仅在未传入 visitorId 时兜底。
     *
     * 必须**确定性**：以前用 `UUID.randomUUID()`，每次构造 XJTULogin 都得到不同指纹，
     * 一旦走到这条兜底就会被学校当成一台新设备，反而多触发一次 MFA 验证。
     * 改为完全基于稳定的 [stableDeviceFingerprintFields] 字段派生，同一台设备恒定；不含随机成分。
     * 这里拿不到 Context（无 ANDROID_ID / 账号），所以与稳定路径的取值不一定相同，
     * 但保证「同设备同值」，足以避免兜底路径自造新设备。
     */
    private fun generateFpVisitorId(): String {
        val seed = (stableDeviceFingerprintFields() + casArchitecture())
            .joinToString("|")
        val hash = casSha256(seed.encodeToByteArray())
        return hash.toHex().take(32)
    }

    /** 这次提交的账号和明文密码（交给 [CasGate] 认「拒过的密码」）；还没拿到凭据时为 null。 */
    private fun submittedCredential(): Pair<String, String>? {
        val u = username ?: return null
        val p = rawPassword ?: return null
        return u to p
    }

    /** 记到账号上，不只是这个站点：换个站点再试一样要验证，只会多交一次密码。 */
    private fun markVerificationRequired() {
        username?.let(CasGate::markVerificationRequired)
    }

    /** 统一认证页面上的提示是不是在说账号密码不对（别的提示如「验证码错误」「账号被锁」不算）。 */
    private fun isCredentialAlert(alert: String): Boolean =
        CREDENTIAL_ALERT_PHRASES.any { alert.contains(it, ignoreCase = true) }

    enum class AccountType {
        UNDERGRADUATE,
        POSTGRADUATE
    }

    companion object {
        /** 统一认证的主机名：只有落在它上面的 401 才算密码被拒。 */
        const val CAS_HOST = "login.xjtu.edu.cn"
        internal const val LOGIN_PATH = "/cas/login"
        internal const val LOGIN_URL = "https://$CAS_HOST$LOGIN_PATH"

        /** 二次认证页才有的隐藏字段。 */
        private const val SEC_STATE_FIELD = "name=\"secState\""

        /** 统一认证页面提示里表示「账号密码不对」的说法。 */
        private val CREDENTIAL_ALERT_PHRASES = listOf("用户名或密码", "密码错误", "账号或密码", "密码不正确")

        /**
         * 判断 HTML 是否为统一认证返回的「Safety Verify」二次认证页面。
         */
        @JvmStatic
        fun isSafetyVerifyPage(html: String): Boolean = CasLoginPages.isSafetyVerifyPage(html)

        /**
         * 判断响应 HTML 是否表明当前业务站点的登录态已失效。
         *
         * 检测两种场景：Safety Verify 页面和统一身份认证登录页。判据在 `:data` 的 `CasLoginPages`
         * （与上一个函数同一个地方，只留一行转发）。
         *
         * 用法：在各子系统的 executeWithReAuth 中，对响应 body 调用此方法，
         *       若返回 true 则 reAuthenticate + 重放请求。
         */
        @JvmStatic
        fun isAuthFailureResponse(html: String): Boolean = CasLoginPages.isAuthFailureResponse(html)

        /**
         * 跟完跳转后仍停在统一认证登录页（直连或经网关）：免密没走通，要提交密码。
         * 比看正文可靠——桌面版登录页的表单在 19KB 之后，预读一小段看不到。
         */
        @JvmStatic
        fun isCasLoginUrl(url: CasUrl): Boolean =
            casPath(url)?.trimEnd('/') == CasEndpoint.LOGIN.path

        /** 停在统一认证的任意页面上（登录、短信验证、报错页…），直连或经网关；不是则返回 null，是则返回路径。 */
        @JvmStatic
        fun casPath(url: CasUrl): String? {
            val plain = casPlainUrl(url)
            return plain.casEncodedPath.takeIf { plain.host == CAS_HOST }
        }

        const val JWXT_URL = "${JwxtSite.BASE}/sys/homeapp/index.do"
    }
}
