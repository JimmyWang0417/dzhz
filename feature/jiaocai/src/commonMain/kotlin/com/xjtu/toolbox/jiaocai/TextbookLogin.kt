package com.xjtu.toolbox.jiaocai

import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.l10n.UiText

/** 取数时登录失效就原地重登一次再取；登不上，或重登后仍失效，把失效抛给调用方。 */
internal suspend fun <T> retryAfterRelogin(relogin: suspend () -> Boolean, fetch: suspend () -> T): T =
    try {
        fetch()
    } catch (e: Exception) {
        if (e !is SessionExpiredFailure || !relogin()) throw e
        fetch()
    }

/** 重登后仍失效时，通用的「请在「我的」中重新登录」帮不上忙，说清是教材系统登不上。 */
internal fun textbookError(e: Exception, action: (ResolvedLanguage) -> String): UiText =
    if (e is SessionExpiredFailure) UiText.dynamic { JiaocaiStrings.of(it).textbookLoginFailed }
    else FriendlyError.uiText(e, action)
