package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.error.AccountSwitchedFailure
import kotlinx.io.IOException

/** 共享的 CAS 状态转移循环；调用方负责持有站点锁与身份代际。 */
internal suspend fun XJTULogin.authenticateSite(
    username: String,
    password: String,
    siteKey: String,
    siteName: String,
    accountType: XJTULogin.AccountType,
    silentLogin: Boolean,
    mfa: MfaCoordinator?,
    /** 短信验证弹窗里显示的名字。 */
    mfaName: String = siteName,
    checkSession: suspend () -> Unit,
) {
    checkSession()
    background = silentLogin || mfa == null
    var result = throughGate(siteName) { login(username, password) }
    loop@ while (true) {
        checkSession()
        when (result.state) {
            LoginState.SUCCESS -> {
                break@loop
            }
            LoginState.FAIL -> {
                val msg = result.message
                // 只有统一认证明确拒了账号密码才熔断（见 LoginResult.credentialRejected）
                if (result.credentialRejected) {
                    throw PasswordInvalidatedException(siteName, msg)
                }
                throw LoginFailedException(SharedDataStrings.current.authLoginFailedDetail(siteName, msg.ifBlank { SharedDataStrings.current.commonUnknownError }))
            }
            LoginState.REQUIRE_MFA -> {
                val ctx = result.mfaContext
                    ?: throw IOException(SharedDataStrings.current.authNoUsableVerification(siteName))
                // 静默流程（后台预热/保活）到此为止：不弹窗、不发短信，交回给用户下次主动进入时处理。
                if (silentLogin) {
                    throw MfaRequiredException(siteName)
                }
                // SAFETY_VERIFY：落到 Safety Verify 页时 CAS 已经下发过短信，
                // 再调 sendVerifyCode 会重复发。MFA_DETECT 才需要主动 POST /send。
                val mgr = mfa ?: throw MfaRequiredException(siteName)
                mgr.requireHost()
                if (ctx.flow == MFAFlow.MFA_DETECT) {
                    try {
                        ctx.sendVerifyCode()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        throw IOException(SharedDataStrings.current.authSendCodeFailed(siteName, e.message.orEmpty()), e)
                    }
                }
                if (!mgr.verifyMfaWithUser(siteKey, mfaName, ctx)) throw MfaCancelledException(siteName)
                checkSession()
                result = throughGate(siteName) { login() }
            }
            LoginState.REQUIRE_CAPTCHA -> {
                throw IOException(SharedDataStrings.current.authCaptchaRequired(siteName))
            }
            LoginState.REQUIRE_ACCOUNT_CHOICE -> {
                result = throughGate(siteName) { login(accountType = accountType) }
            }
        }
    }
}

/**
 * 闸门没放行、密码没有提交的两种情况，换成界面认得的异常：
 * 这组密码早就被拒过，和刚被拒一样要用户更新密码；账号在等短信验证，和当场撞上一样留给用户处理。
 */
internal inline fun <T> throughGate(siteName: String, attempt: () -> T): T = try {
    attempt()
} catch (e: CasGate.RejectedException) {
    throw PasswordInvalidatedException(siteName, e.message.orEmpty())
} catch (_: CasGate.VerificationRequiredException) {
    throw MfaRequiredException(siteName)
}

/**
 * 添加账号时顺带登好一网通办。教务已经登上，说明账号密码没问题，一网通办自己出错不让添加失败，用到时再登。
 * 密码被拒、用户取消验证、中途切了账号，仍算添加失败。
 */
internal suspend fun warmUpYwtb(login: suspend () -> Unit) {
    try {
        login()
    } catch (e: Exception) {
        when (e) {
            is kotlinx.coroutines.CancellationException, is PasswordInvalidatedException,
            is MfaCancelledException, is AccountSwitchedException -> throw e
            else -> com.xjtu.toolbox.platform.Log.w("CasAuthentication", "添加账号时一网通办没登上，用到时再登：${e.message}") // l10n-ignore
        }
    }
}

/** 登录流程走完了但没登上，也不是密码的问题；网络不通不在内。 */
internal class LoginFailedException(message: String) : IOException(message)

/**
 * 本账号凭据明确无效时抛出。
 * SessionManager 接收此异常后设置全局失效状态，阻断其余站点同一账号的后续登录尝试。
 *
 * 下面四个异常都实现 `UserFacingFailure`：message 是给用户看的中文短句，界面原样显示
 * （文案口径只在 :core 的 `error/FriendlyError.kt` 一处）。父类型保持 `java.io.IOException`
 * 不变 —— 站点层是按 IOException 记「本次登录失败、进冷却」的。
 */
class PasswordInvalidatedException(
    val siteName: String = "",
    message: String = SharedDataStrings.current.authInvalidCredentials,
) : IOException(message), UserFacingFailure, com.xjtu.toolbox.error.CampusAuthenticationBlocked

/** 用户在短信验证码弹窗里点了取消（或等待超时）。 */
class MfaCancelledException(val siteName: String) : IOException(SharedDataStrings.current.authMfaCancelled(siteName)), UserFacingFailure, com.xjtu.toolbox.error.AuthenticationCancelled

/** 登录还没完成就切换了账号，这次登录已作废。 */
class AccountSwitchedException(val siteName: String) : IOException(SharedDataStrings.current.authAccountSwitchedCancelled(siteName)), UserFacingFailure, AccountSwitchedFailure

class LoginCooldownException(
    val siteName: String,
    val retryAfterSeconds: Long,
) : IOException(SharedDataStrings.current.authLoginDeferred(siteName, retryAfterSeconds)), UserFacingFailure, com.xjtu.toolbox.error.SiteAuthenticationDeferred

/** 保留 HTTP 状态，业务判据不依赖本地化文案。 */
internal class CampusHttpError(val status: Int) : IOException(SharedDataStrings.current.authServiceHttpError(status))
