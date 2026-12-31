package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginCooldownException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings

/**
 * 站点登录失败的原因写成给模型看的状态行；[e] 为 null 是没登录。
 *
 * 原因要分开写：被熔断、撞上短信验证、单纯断网时，一律说「去登录」会把用户支去做一件解决不了问题的事。
 * 怎么跟用户说、让用户做什么由模型自己判断。
 */
fun loginFailureReply(type: LoginType, e: Throwable?): String = when (e) {
    is MfaRequiredException -> ToolReply.loginFailed(type.label, "sms_verification_required_in_app")
    is MfaCancelledException -> ToolReply.loginFailed(type.label, "sms_verification_cancelled")
    is CasGate.ThrottledException -> ToolReply.loginFailed(type.label, "cas_throttled", e.message)
    is PasswordInvalidatedException -> ToolReply.loginFailed(type.label, "cas_password_invalid; auto_login: off")
    is LoginCooldownException -> ToolReply.loginFailed(type.label, "cooldown; retry_after_s: ${e.retryAfterSeconds}")
    is AuthExpiredException -> ToolReply.loginFailed(type.label, "no_saved_credentials")
    null -> ToolReply.notLoggedIn(type.label)
    else -> ToolReply.loginFailed(type.label, "connection", FriendlyError.of(e, SharedDataStrings.current.commonConnectFailedPrefix(type.label)))
}
