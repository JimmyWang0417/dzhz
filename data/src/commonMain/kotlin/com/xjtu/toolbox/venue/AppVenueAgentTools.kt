package com.xjtu.toolbox.venue

import com.xjtu.toolbox.agent.loginFailureReply
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LoginCooldownException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.ensureSite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 直连场馆站的三端共用；[interactive] 同 `AgentToolRegistry.allowInteractiveLogin`，后台调用不弹短信验证。 */
fun venueAgentTools(sessionManager: SessionManager, interactive: Boolean = false): VenueAgentTools = VenueAgentTools(
    source = {
        withContext(Dispatchers.IO) {
            val source = AppVenueSource(sessionManager.ensureSite(LoginType.VENUE, silent = !interactive, userInitiated = interactive))
            if (interactive) source else SilentVenueSource(source)
        }
    },
    loginFailure = { loginFailureReply(LoginType.VENUE, it) },
    isLoginFailure = {
        it is MfaCancelledException || it is MfaRequiredException || it is PasswordInvalidatedException ||
            it is LoginCooldownException || it is CasGate.ThrottledException
    },
)

/** 查询途中会话失效时也静默重登，不发短信。 */
private class SilentVenueSource(private val source: VenueSource) : VenueSource by source {
    override suspend fun venues() = withContext(SilentReAuth()) { source.venues() }
    override suspend fun slots(serviceId: Int, date: String) = withContext(SilentReAuth()) { source.slots(serviceId, date) }
}
