package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.io.IOException

/** 「站点登录态已失效」的共享基类。 */
open class SessionExpiredException(
    val siteName: String = "",
    message: String = if (siteName.isEmpty()) SharedDataStrings.current.authSessionExpired else SharedDataStrings.current.authSessionExpiredSite(siteName),
) : IOException(message), SessionExpiredFailure
