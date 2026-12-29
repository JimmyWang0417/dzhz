package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.io.IOException

/** 只需走完 CAS、落到本站就算登录成功的站点。 */
internal class LandingCasLogin(
    private val entryUrl: String,
    private val targetHost: String,
    existingClient: CasClient,
    visitorId: String?,
    cachedRsaKey: String?,
    requireHttpsCredentials: Boolean = false,
) : XJTULogin(entryUrl, existingClient, visitorId, cachedRsaKey, requireHttpsCredentials = requireHttpsCredentials) {
    override fun postLogin(response: CasResponse) {
        if (casAtSite(response.casUrl.toString(), targetHost)) return
        client.casCall(CasRequest(entryUrl)).casUse { retry ->
            val body = retry.casText()
            if (XJTULogin.isSafetyVerifyPage(body)) throw SafetyVerifyRequiredException(retry, body)
            if (!casAtSite(retry.casUrl.toString(), targetHost)) {
                throw IOException(SharedDataStrings.current.authHostLoginIncomplete(targetHost))
            }
        }
    }
}
