package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.RequestBody
import okio.BufferedSink

/** OkHttp HTTP follow-ups must not replay a mutation, even with Retry-After: 0. */
internal class SportsWriteBody(internal val delegate: RequestBody) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    override fun isOneShot() = true
}

internal class CampusSportsHttp(private val site: SiteSession) : CampusSportsTransport {
    private val accountEpoch = AccountContext.switchEpoch

    override suspend fun moduleUrl(module: SportsFitnessModule): String {
        checkAccount()
        return FitnessProtocol.buildModuleUrl(site.localToken.toMap(), module.url)
    }

    override suspend fun request(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement = withContext(Dispatchers.IO) {
        checkAccount()
        val loginEpoch = site.loginEpoch
        try {
            execute(path, fields, legacy, write)
        } catch (e: AuthExpiredException) {
            if (write) throw e
            val credentials = site.manager?.credentials ?: throw e
            checkAccount()
            site.ensureLogin(credentials.first, credentials.second, force = true, staleEpoch = loginEpoch)
            checkAccount()
            // Rebuild the encrypted payload using the NEW token, rather than replaying old ciphertext.
            execute(path, fields, legacy, write = false)
        }
    }

    private suspend fun execute(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement {
        checkAccount()
        val client = site.client
        val tokens = site.localToken.toMap()
        val request = sportsRequest(tokens, path, fields, legacy).toFitnessRequest(write)
        checkAccount()
        val response = try {
            if (write) {
                // An enrollment/booking is never retried, redirected or replayed after login.
                client.newBuilder().retryOnConnectionFailure(false)
                    .followRedirects(false).followSslRedirects(false).build()
                    .newCall(site.decorateRequest(request.newBuilder()).build()).execute()
            } else {
                // Keep the captured backend/cookies paired with the captured token across account changes.
                // Authentication recovery is performed above, rebuilding this request after login.
                client.newCall(site.decorateRequest(request.newBuilder()).build()).execute()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            if (write) throw SportsWriteUncertainException(e)
            throw e
        }
        response.use {
            val text = try {
                it.body.string()
            } catch (e: java.io.IOException) {
                if (write) throw SportsWriteUncertainException(e)
                throw e
            }
            checkAccount()
            if (site.isAuthFailureResponse(it, text) || sportsAuthFailure(text)) {
                throw AuthExpiredException("校园体育")
            }
            if (!it.isSuccessful) {
                if (write) throw SportsWriteUncertainException(java.io.IOException("HTTP ${it.code}"))
                FitnessProtocol.checkNotServerError(it.code)
                throw CampusSportsFailure("学校体育服务响应 ${it.code}")
            }
            return try {
                decodeSportsResponse(text, requireAcknowledgement = write,
                    keepEnvelope = path == FitnessEndpoint.GRADUATION.path)
            } catch (e: CampusSportsFailure) {
                throw e
            } catch (e: Exception) {
                if (write) throw SportsWriteUncertainException(e)
                throw CampusSportsFailure("学校体育服务返回的数据无法解析")
            }
        }
    }

    private fun checkAccount() {
        if (AccountContext.switchEpoch != accountEpoch) throw AccountSwitchedException("校园体育")
    }
}
