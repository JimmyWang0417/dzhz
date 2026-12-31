package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.platform.Log

/**
 * 后台取站点：静默登录，绝不弹短信验证窗。要短信验证、密码已失效时返回 null——这两种重试也没用，
 * 还会再提交一次密码，调用方应当直接结束这一轮。网络等临时故障照常抛出，由调用方退避。
 */
suspend fun SessionManager.silentSite(type: LoginType): SiteSession? = try {
    ensureSite(type, silent = true)
} catch (e: MfaRequiredException) {
    Log.d("SilentSite", "${type.name} requires SMS verification; skipping round")
    null
} catch (e: PasswordInvalidatedException) {
    Log.d("SilentSite", "${type.name} password invalidated; skipping round")
    null
}
