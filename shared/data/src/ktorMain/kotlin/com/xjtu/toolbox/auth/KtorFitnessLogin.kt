package com.xjtu.toolbox.auth

import com.xjtu.toolbox.fitness.FitnessLaunch
import com.xjtu.toolbox.fitness.FitnessWire
import kotlin.coroutines.cancellation.CancellationException

/** One fitness launch belongs to the CampusSession that performed CAS login. */
internal class KtorFitnessLogin(
    existingClient: CasClient,
    visitor: String?,
    publicKey: String?,
) : XJTULogin(FitnessWire.LOGIN_URL, existingClient, visitor, publicKey) {
    private var launch: FitnessLaunch? = null

    override fun isLanding(url: CasUrl): Boolean =
        FitnessWire.isFitnessCallback(url.toString()) &&
            runCatching { FitnessWire.extractLaunch(url.toString()) }.isSuccess

    override fun postLogin(response: CasResponse) {
        FitnessWire.checkNotServerError(response.code)
        val accepted = runCatching { FitnessWire.extractLaunch(response.casUrl.toString()) }.getOrNull()
            ?: client.casCall(CasRequest(FitnessWire.LOGIN_URL)).let {
                FitnessWire.checkNotServerError(it.code)
                FitnessWire.extractLaunch(it.casUrl.toString())
            }
        val info = client.casSingleHop(FitnessWire.userInfoRequest(accepted))
        require(FitnessWire.userInfoResponse(info.code, info.casText()) != null) { "体测会话初始化失败" }
        launch = accepted
        try {
            FitnessWire.checkLoginRequest(tokens())?.let {
                val legacy = client.casSingleHop(it)
                FitnessWire.checkLoginResponse(legacy.code, legacy.casText())
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The modern API remains available. Legacy reads can refresh the session on demand.
        }
    }

    fun tokens(): Map<String, String> {
        val current = launch ?: throw AuthExpiredException("校园体育")
        return buildMap { FitnessWire.writeTokens(this, current) }
    }

    fun scoreRequest(path: String, fields: Map<String, String>, legacy: Boolean): CasRequest {
        require(path in setOf("fitness/fitnessYear", "Report/getStudentScore"))
        val current = launch ?: throw AuthExpiredException("校园体育")
        if (legacy) return FitnessWire.formRequest(path, fields.toList(), legacy = true, current.referer)
        val extra = if (path == "fitness/fitnessYear") mapOf("from" to 1) else fields
        return FitnessWire.encryptedRequest(path, FitnessWire.buildApiPayload(current.session, extra), current.referer)
    }
}
