package com.xjtu.toolbox.jwapp

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionExpiredException
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings

/** [studentId] 默认取当前账号（桌面、网页服务端的账号就是学号），安卓传登录状态里的用户名。 */
fun AppJwappScoreSource(
    sessionManager: SessionManager,
    studentId: () -> String? = { AccountContext.activeAccountId },
) = AppJwappScoreSource(
    jwapp = {
        sessionManager.getSiteOrNull(LoginType.JWAPP.siteKey()) ?: throw SessionExpiredException(
            SharedDataStrings.current.jwappSiteName, SharedDataStrings.current.jwappSessionMissing,
        )
    },
    openJwxt = { sessionManager.ensureSite(LoginType.JWXT, silent = true) },
    studentId = studentId,
)
