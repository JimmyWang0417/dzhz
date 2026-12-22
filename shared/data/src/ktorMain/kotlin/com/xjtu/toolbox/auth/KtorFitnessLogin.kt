package com.xjtu.toolbox.auth

import com.xjtu.toolbox.fitness.FitnessLoginFlow
import com.xjtu.toolbox.fitness.FitnessLaunch
import com.xjtu.toolbox.fitness.FitnessWire

/** One fitness launch belongs to the CampusSession that performed CAS login. */
internal class KtorFitnessLogin(
    existingClient: CasClient,
    visitor: String?,
    publicKey: String?,
) : XJTULogin(FitnessWire.LOGIN_URL, existingClient, visitor, publicKey) {
    private var launch: FitnessLaunch? = null

    override fun isLanding(url: CasUrl): Boolean = FitnessWire.launchOrNull(url.toString()) != null

    override fun postLogin(response: CasResponse) {
        launch = null
        FitnessWire.checkNotServerError(response.code)
        launch = FitnessLoginFlow { request ->
            if (request.form == null) client.casCall(request) else client.casSingleHop(request)
        }.finish(response)
    }

    fun tokens(): Map<String, String> {
        val current = launch ?: throw AuthExpiredException("校园体育")
        return buildMap { FitnessWire.writeTokens(this, current) }
    }

    fun scoreRequest(path: String, fields: Map<String, String>, legacy: Boolean): CasRequest {
        val current = launch ?: throw AuthExpiredException("校园体育")
        return FitnessWire.scoreRequest(current.session, current.referer, path, fields, legacy)
    }
}
